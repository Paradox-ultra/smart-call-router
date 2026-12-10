# Feasibility report

**Target:** Samsung Galaxy F55 5G (One UI, Android 14+) · boAt Lunar Discovery Neo (Bluetooth-calling watch) · any Bluetooth earbuds with a hands-free (calls) profile.
**Constraint:** ordinary sideloaded / Play-store app: no root, no system privileges, no hidden APIs, no accessibility automation.

## Verdict in one paragraph

The requested behaviour **is achievable with public APIs on Android 12+**, with one honest caveat. Android lets a *watch companion app* manage ongoing calls: when the user links the watch through the Companion Device Manager (CDM) with the watch profile, Android grants the app `MANAGE_ONGOING_CALLS`. Telecom then binds the app's `InCallService` during every call. That service can read the available call-audio endpoints and ask Telecom to switch between them, all without replacing Samsung's phone app. **The caveat:** the boAt watch answers calls the same way any Bluetooth headset does (Bluetooth Hands-Free Profile). When a hands-free device answers, Android usually makes it the active call-audio device. So audio briefly lands on the watch, and the app then moves it to the earbuds or the phone, typically within about a second. No public API can stop the watch from taking audio at the moment it answers. Only the watch firmware could change that, and boAt publishes no SDK for it.

## What each device is, to Android

| Device | Bluetooth profiles | What Android sees |
|---|---|---|
| Phone (P) | Audio gateway | Owns the SIM and the call; Telecom decides the audio route |
| Earbuds (E) | HFP (calls: mic + speaker), A2DP (media) | A hands-free headset |
| Watch (S) — boAt Lunar Discovery Neo | HFP over its "BT calling" connection, plus BLE for the boAt Crest app | **Also a hands-free headset** with its own mic and speaker. It is not a separate calling endpoint (no SIM/eSIM) and not merely a remote |

HFP carries both the control commands (answer `ATA`, hang up `AT+CHUP`) and the call audio (SCO). A watch cannot send HFP "answer" without being an HFP audio device. That is why, on this watch, answering and audio are coupled at the Bluetooth level.

## Investigation results

1. **Telecom / `InCallService`.** Telecom binds `InCallService`s only for: the default dialer, system car-mode UIs, privileged/system apps, and **companion apps holding `MANAGE_ONGOING_CALLS`** (Android 12+), which is obtained by linking a wearable through CDM. The InCallService reference lists all three steps: declare the permission, link a physical wearable through CDM, and implement the service. Smart Call Router uses this companion path.
2. **Endpoint APIs.** API 31–33: `CallAudioState` + `setAudioRoute()` / `requestBluetoothAudio()` (deprecated in 34, still functional). API 34+: `onAvailableCallEndpointsChanged`, `onCallEndpointChanged`, `requestCallEndpointChange()` with a result callback. Both are only callable from a bound `InCallService`. `AudioManager.setCommunicationDevice()` is meant for an app's *own* VoIP audio and is not used for cellular calls.
3. **Bluetooth profiles.** See table above. Media (A2DP) connection never implies call audio; the app tracks HFP separately.
4. **Watch answer without watch audio?** **Not natively** on HFP watches: answering from the watch normally activates it as the audio device. **Closest reliable implementation:** let the watch answer natively, detect the route change in the `InCallService`, and immediately request the earbuds (if connected) or the phone. The request is verified by observing the new endpoint, not assumed.
5. **Watch role:** a Bluetooth hands-free audio device that also acts as the call remote, through the same profile.
6. **Background execution.** No foreground service is needed: Telecom binds the service only while calls exist, and that keeps the process alive. Bluetooth state is event-driven (system broadcasts), with no polling. No battery-optimisation exemption is needed.
7. **OEM differences.** Samsung One UI supports CDM watch associations (Samsung's own Galaxy Wearable uses them), but whether One UI grants the companion app call access must be confirmed on the actual F55. Some OEM builds also limit how many Bluetooth audio devices can be connected at once (Developer options → "Maximum connected Bluetooth audio devices").
8. **Privileges.** No root, no system/privileged status, no device owner, no accessibility service, no default-dialer role.

## Per-behaviour verdicts

| Requirement | Verdict | How |
|---|---|---|
| P+S+E: answer from E, audio on E | ✅ Reliable | Native; app re-asserts E if Android picks something else |
| P+S+E: answer from S, audio on E | ⚠️ Works with short handover | Watch answers natively → app moves audio to E (≈1 s, verified) |
| P+S: answer from S, audio on P | ⚠️ Works with short handover | Watch answers → app moves audio to earpiece (or speaker, by setting) |
| P+E: answer from E or P, audio on E | ✅ Reliable | |
| P only | ✅ Native | Nothing to do |
| Never choose S for audio | ✅ Enforced | Locked rule; app moves audio off the watch whenever it appears there |
| E drops mid-call → P, not S | ✅ Enforced | Android may fall back to the watch; app moves it to P |
| E reconnects mid-call → back to E | ✅ | Auto, or one-tap notification ("ask first" setting) |
| Watch answer/reject button | ✅ Native | The watch's own Bluetooth calling; the app adds nothing and claims nothing extra |
| Emergency calls untouched | ✅ | Detected via call properties + `isEmergencyNumber`; routing skipped |
| No auto-answer | ✅ | The app never answers or places calls |
| Earbud battery level | ❌ Not available | Android has no public battery API for Bluetooth devices; shown as "Not exposed" |
| Zero watch audio, ever | ❌ Not possible without watch-firmware support | See caveat |

## Manual settings the user must check

- Watch: keep **"Phone calls"** enabled for the watch's calling entry in Android Bluetooth settings (needed for answering from the watch).
- Earbuds: keep **"Calls"** enabled for the earbuds.
- If earbuds and watch can't both stay connected: Developer options → **Maximum connected Bluetooth audio devices** → 2 or more.
- Link the watch once in **Smart Call Router → Devices → Link watch**. Android shows its own confirmation sheet.

## Fallbacks if Android refuses call access on a given build

1. *Manual, works everywhere:* turn **off** "Phone calls" for the watch. Then the watch can't take audio, but also can't answer.
2. *Not implemented in v1, possible later:* become the default phone app (`ROLE_DIALER`) to get the same routing APIs. This replaces Samsung's dialer and call screen, so it would only ship as an explicit opt-in.

## Open questions (assumed defaults in v1)

1. Earbuds brand and model: any HFP earbuds work. Tag them in Devices.
2. Phone fallback: **earpiece** by default (loudspeaker selectable).
3. Manual override: a manual phone/speaker choice is **respected for the current call** unless Strict mode is on. A manual *watch* choice is never respected.
