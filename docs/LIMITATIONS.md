# Known limitations

| Area | Limitation | Why | Workaround |
|---|---|---|---|
| Watch answer | Audio may play on the watch for about a second before moving | HFP watches become the active audio device when they answer; no public API or boAt SDK prevents it | None from an app. To avoid it entirely, disable "Phone calls" for the watch (and lose watch answering) |
| Android 11 and older | Not supported | The watch companion profile that grants call access arrived in Android 12 | — |
| OEM builds | A vendor may not grant `MANAGE_ONGOING_CALLS` to companion apps | Role/permission policy is OEM-configurable | Diagnostics shows "Call access: Not granted"; use the manual workaround |
| Watch not shown when linking | Android's companion sheet lists only devices it can see | Some watches stop advertising while connected | Turn the watch's Bluetooth calling off/on, keep it near, retry |
| Bluetooth names (Android 14+) | Telecom names Bluetooth endpoints without addresses; the app matches by name | API design | Avoid giving two devices the same name |
| Earbud battery | Not shown | No public API | — |
| Multiple audio devices | Some builds allow only one connected headset | OEM limit | Developer options → Maximum connected Bluetooth audio devices |
| Emergency calls | Never routed | By design | Use the call screen |
| VoIP calls (WhatsApp etc.) | Not managed | Those apps route their own audio | — |
