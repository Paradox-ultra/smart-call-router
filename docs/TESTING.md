# Testing

## Automated (runs on every push in GitHub Actions)

`app/src/test/.../CallRoutingPolicyTest.kt` covers all 12 required policy cases, plus strict/manual modes and an exhaustive "watch is never chosen" sweep across every trigger, setting and endpoint combination.
`CallRoutingCoordinatorTest.kt` covers watch-answer handover, failed and rejected switches (never reported as success), debouncing, the loop guard, earbuds drop/reconnect, manual choices, emergency calls and end-of-call reset, using a fake Telecom on virtual time.

```
gradle :app:testDebugUnitTest
```

## Physical-device checklist

Bluetooth routing must be tested on real hardware. Record pass/fail and the Diagnostics "Copy report" for each run.

**Setup**
- [ ] Fresh install → grant Nearby devices + Notifications
- [ ] Tag earbuds and the watch's *calling* entry in Devices
- [ ] Link watch → Android sheet appears → Diagnostics shows "Call access: Granted"
- [ ] First call after linking → Diagnostics shows "Attached to a call this session: Yes"

**Core matrix** (incoming call from a second phone)
- [ ] P+S+E, answer on earbuds → audio on E, confirmed
- [ ] P+S+E, answer on watch → audio moves to E within ~1–2 s; note any audio heard on the watch
- [ ] P+S+E, answer on phone screen → audio on E
- [ ] P+S, answer on watch → audio moves to phone earpiece (repeat with Loudspeaker setting)
- [ ] P+E, answer on earbuds / phone → E
- [ ] P only → earpiece, nothing else happens
- [ ] Outgoing call from Samsung dialer with E connected → E

**Mid-call**
- [ ] E disconnected (case closed) → audio to P, never S
- [ ] E reconnected → back to E (auto); repeat with "Ask before switching back" → notification button works
- [ ] Watch disconnects/reconnects → route unchanged
- [ ] Select Speaker in Samsung's call screen → stays on speaker; with Strict mode → returns to E
- [ ] Select the watch in Samsung's call screen → app moves audio off it
- [ ] Hold/resume and call waiting → route sane after each

**Connection order:** connect E then S, S then E, and both before/after the call starts.

**Robustness**
- [ ] Bluetooth off/on during a call · phone reboot then first call · revoke Nearby devices · force-stop app then call (Telecom must rebind) · rapid earbuds in/out ×10 (no loop; stops after 8 switches)
- [ ] Emergency number test only where legally allowed (e.g. carrier test number); otherwise verify the code path via unit test

**Devices / versions:** minimum Android 12 device + Galaxy F55 (One UI, Android 14/15/16) · at least one earbuds model · boAt Lunar Discovery Neo with the Crest app installed.
