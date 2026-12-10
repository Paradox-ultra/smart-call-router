# Design

## Behaviour matrix (confirmed interpretation)

| Connected when a call arrives | Answer from | Mic + speaker |
|---|---|---|
| P + S + E | E (preferred) or S | **E**. If S answers, audio briefly hits S and is moved to E |
| P + S | S or P | **P** (earpiece by default). If S answers, audio is moved off S to P |
| P + E | E or P | **E** |
| P | P | **P** |

Mid-call events:

| Event | Response |
|---|---|
| E connects | Switch to E (auto, or one-tap notification if "Ask before switching back") |
| E disconnects | Switch to P; never S (even if Android falls back to S) |
| S connects / disconnects | No change |
| User picks a route in the call screen | Respected for this call (unless Strict mode); a watch choice is reversed |
| Call ends | Temporary state cleared |
| Emergency call | Never touched |

## Architecture

```
app/src/main/java/com/paradox/smartcallrouter/
  presentation/         Compose UI: dashboard, devices, settings, diagnostics, theme
  domain/
    model/              BtDevice, RouteEndpoint, LiveCallState, RoutingSettings…
    routing/            CallRoutingPolicy (pure rules) + CallRoutingCoordinator (debounce, verify, loop guard)
  data/
    bluetooth/          DeviceConnectionRepository (event-driven HFP/A2DP/ACL state), DeviceClassifier (suggestions only)
    telecom/            CallStateRepository (link to the bound InCallService)
    preferences/        UserPreferencesRepository (DataStore: settings + device tags)
    deviceintegrations/ WatchControlRepository (Companion Device Manager watch link → MANAGE_ONGOING_CALLS)
    log/                RoutingEventLogger (in-memory; file only when diagnostics on; redacts numbers)
  service/
    callmonitor/        RouterInCallService (companion InCallService, no UI)
    notification/       CallNotifier + RouteActionReceiver
```

| Component | Responsibility |
|---|---|
| `CallRoutingPolicy` | Deterministic decision: Keep / Switch / Suggest / Unavailable. Pure Kotlin, exhaustively tested |
| `CallRoutingCoordinator` | Coalesces noisy events (300 ms debounce), one request at a time, confirms by observation (3 s timeout, one retry), detects manual choices, stops after 8 switches per call |
| `RouterInCallService` | Maps `CallEndpoint`/`CallAudioState` to `RouteEndpoint`s; executes requests with `requestCallEndpointChange` (34+) or `setAudioRoute`/`requestBluetoothAudio` |
| `DeviceConnectionRepository` | Paired vs connected vs calls-profile vs media-profile, from system broadcasts |
| `WatchControlRepository` | CDM association with `DEVICE_PROFILE_WATCH`; reports whether call access was granted (`TelecomManager.hasManageOngoingCallsPermission`) |
| `UserPreferencesRepository` | Settings and **user-confirmed** device roles. Routing never uses guesses |

Vendor integrations sit behind `WatchControlRepository`. A future Wear OS or Samsung integration can be added there without touching the policy.

## Key design decisions

- **Only confirmed tags drive routing.** Bluetooth-calling watches often report a headset class, so a wrong guess could send calls to the watch. Name/class heuristics are shown as suggestions only.
- **Success only when observed.** "Earbuds are handling the call" appears only after Telecom reports the earbuds as the current endpoint.
- **The watch rule is locked.** `neverWatchAudio` is forced to `true` in storage and ignored by the policy.
- **No second call UI.** Samsung's call screen and ringtone are untouched. The app adds one quiet, low-priority status notification with route buttons.

## UX

- **Home:** a status banner ("Ready — Earbuds preferred", "Earbuds disconnected — Phone audio fallback", "Audio is on the watch — moving it…"), setup steps until complete, a priority strip (Earbuds → Phone → Watch: control only), Phone / Watch / Earbuds cards, a *Current call routing* panel (Answer control, Microphone, Speaker, Watch audio: Never preferred), and recent events.
- **Devices:** every paired device with Paired / Connected / Calls / Media / Linked pills; role chips (Earbuds / Watch / Ignore); "Link watch to enable call routing".
- **Settings:** the spec's switches (watch rule shown locked on); phone fallback Earpiece/Loudspeaker.
- **Diagnostics:** capabilities, live endpoints, last decision and whether it was requested/confirmed/failed, event log, copy report, clear log.
- **Accessibility:** 48 dp+ touch targets, TalkBack labels on switches/buttons, a polite live region on the status banner, dynamic colour with light and dark themes, scrollable layouts.

## Permissions and roles

| Permission / role | Type | Why | If denied |
|---|---|---|---|
| `BLUETOOTH_CONNECT` | Runtime (12+) | Read paired devices, their names and profile connections | Device cards empty; routing can't identify earbuds/watch |
| `POST_NOTIFICATIONS` | Runtime (13+) | Status notification + reconnect prompt | Routing still works, silently |
| `REQUEST_COMPANION_PROFILE_WATCH` | Normal | Ask to link the watch with the watch profile | Can't link |
| `MANAGE_ONGOING_CALLS` | Granted only via the watch-companion role | Lets Telecom bind the `InCallService` | No routing; status only |
| `BIND_INCALL_SERVICE` | Protects our service | Only Telecom can bind it | — |
| Default dialer role | **Not used** | — | — |

Not requested: contacts, call log, SMS, phone state, location, microphone, internet, notification listener, accessibility.
