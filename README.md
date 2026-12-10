# Smart Call Router

**Answer from your smartwatch. Talk through your earbuds.**
An open-source Android app that keeps call audio where you want it: **earbuds first, phone as fallback, watch never**, while your watch stays a handy Answer button.

[Website](https://paradox-ultra.github.io/smart-call-router/) · [Download APK](https://github.com/Paradox-ultra/smart-call-router/releases/latest) · [Feasibility report](docs/FEASIBILITY.md)

## Why

Bluetooth-calling watches (boAt, Noise, Fire-Boltt, Amazfit…) connect to your phone as a full hands-free headset. Tap Answer on the watch and Android sends the call audio to the watch's tiny mic and speaker, even when your earbuds are in. Smart Call Router moves it back.

| Connected | Answer from | Mic + speaker |
|---|---|---|
| Phone + Watch + Earbuds | Earbuds or Watch | **Earbuds** |
| Phone + Watch | Watch or Phone | **Phone** |
| Phone + Earbuds | Earbuds or Phone | **Earbuds** |
| Phone only | Phone | **Phone** |

If earbuds die mid-call, audio goes to the phone, never the watch. When they come back, the call moves back to them.

## How it works (no root, no hacks)

On Android 12+, an app linked to a watch through Android's **Companion Device Manager** can be granted `MANAGE_ONGOING_CALLS`. Telecom then binds the app's `InCallService` during calls, and the app can switch the call-audio endpoint (`requestCallEndpointChange` on Android 14+, `setAudioRoute` / `requestBluetoothAudio` on 12–13). Samsung's (or any) phone app stays your dialer and call screen.

**Honest caveat:** when the watch answers, Android briefly makes the watch the audio device (that's how Bluetooth hands-free works). The app moves audio away within about a second and confirms the switch before saying it's done. See [Known limitations](docs/LIMITATIONS.md).

## Install and set up

1. Install the APK from [Releases](https://github.com/Paradox-ultra/smart-call-router/releases/latest) (Android 12+).
2. Open it → allow **Nearby devices** and **Notifications**.
3. **Devices** → tag your earbuds as *Earbuds* and your watch's calling entry as *Watch*.
4. Tap **Link watch to enable call routing** → confirm Android's sheet.
5. Make a test call. **Diagnostics** should show *Call access: Granted* and *Attached to a call: Yes*.

## Build

```
gradle :app:testDebugUnitTest   # routing policy tests
gradle :app:assembleRelease     # app/build/outputs/apk/release/
```
JDK 17, Android SDK 35. CI builds every push; tags `v*` publish a release. Rename the app with `-PappName="My Name"`.

## Docs

[Feasibility](docs/FEASIBILITY.md) · [Design, UX, permissions](docs/DESIGN.md) · [Testing](docs/TESTING.md) · [Limitations](docs/LIMITATIONS.md) · [Release checklist](docs/RELEASE_CHECKLIST.md)

## Privacy

No internet permission, no account, no analytics, no call recording. Caller numbers and names are never logged or shown by the app. Diagnostics logging is off by default and stays on the phone.

## License

MIT
