# Safety review

Lolla Gauges is built so that it cannot change anything on the car. This file records how
that is enforced and the review done for each feature. Any change that touches what is sent
to the adapter must add an entry here.

## The rules

1. **Read-only allowlist.** `obd/CommandGuard` lists every command the app may send. Anything
   else is refused before it is written.
2. **Two independent checks.** `ElmSession.send` checks each command, and `obd/GuardedOutput`
   sits directly on the Bluetooth link and checks each complete line again. Partial lines and
   stray bytes never reach the adapter.
3. **Pinned by tests.** `CommandGuardTest.theAllowlistIsExactlyThis` enumerates the whole
   allowlist. Adding a command fails the build until the test is changed too, and the APK is
   not produced while any test fails.
4. **No write services, ever.** Clearing codes (04), controlling systems (08), manufacturer
   diagnostic sessions, ECU reset, security access, writing data, actuator tests, flashing,
   custom headers and raw CAN frames are not on the list and must not be added.
5. **Don't keep a parked car awake.** With the ignition off the app asks the car less and less
   often, and disconnects after 15 minutes with no screen showing.

## The complete allowlist

| Command | What it does | Why it cannot affect the car |
|---|---|---|
| `01xx` | OBD-II service 01: report one current value | Defined as read-only in the OBD-II standard |
| `03` | Report stored trouble codes | Report only, takes no parameters |
| `07` | Report pending trouble codes | Report only, takes no parameters |
| `0A` | Report permanent trouble codes | Report only, takes no parameters |
| `ATZ` | Restart the adapter | Adapter only |
| `ATE0` `ATL0` `ATS0` | Adapter text formatting | Adapter only |
| `ATH0` `ATH1` | Hide/show which computer a reply came from | Adapter only; changes how replies are printed |
| `ATAT1` | Adapter timing | Adapter only |
| `ATSP0` | Adapter picks the car's protocol automatically | Adapter only |
| `ATRV` | Adapter reports voltage at the OBD port | Adapter only; no message is sent to the car |

## Review log

| Feature | Sent to the car | Verdict |
|---|---|---|
| Gauges | `01xx` | Read-only |
| Bluetooth LE link | Nothing new; same commands through the same guards | No change in risk |
| Engine code reader | `0101`, `03`, `07`, `0A`; adapter `ATH1`/`ATH0` | Read-only. Cannot clear codes: `04` stays blocked and is tested as blocked |
| Performance timers | Nothing new. Watches the speed value already being read; while that screen is open only speed and RPM are polled | Read-only |
| Battery health | Nothing new. Uses `ATRV` (adapter) and the RPM value already being read; reads `ATRV` more often while the engine is off | Read-only, no extra traffic on the car's network |
| Service reminders | `01A6` odometer where the car supports it, plus the `0180`/`01A0`/`01C0` "what do you support" questions | Read-only (service 01). Does not reset the car's own maintenance message |
| Android Auto pages and alerts | Nothing new. A scan from the car screen is the same read-only scan | Read-only |
| Themes, layouts, sizing | Nothing | Display only |
| Health check | No new commands. About once a second it reads one extra service 01 value (coolant, fuel trims, air flow, manifold pressure, ECU voltage, oil temp), speed is read every cycle, and one read-only code scan (`0101`, `03`, `07`, `0A`) runs per connection | Read-only. The history is stored on the phone only |
| Gauge information cards (tap a gauge) | Nothing. Text built into the app, plus values already being read | Display only |

## What software cannot rule out

- The adapter draws a little power while plugged in. Unplug it if the car will sit for a week.
- The adapter accepts connections from any phone in range, and other apps are not read-only.
- Cheap adapters can have firmware faults of their own. This app sends only standard requests
  of the kind every scan tool sends.
