# Release checklist

**Privacy**
- [ ] No INTERNET permission in the merged manifest (`aapt dump permissions`)
- [ ] No caller numbers/names in logs or notifications (grep the code for `handle`, `callerDisplayName`)
- [ ] Diagnostics file only written while logging is on; "Clear log" deletes it
- [ ] Backups disabled for app data

**Battery and reliability**
- [ ] No foreground service, alarms or polling loops
- [ ] Bluetooth receivers registered once; no leaks after rotation
- [ ] Physical-device checklist (TESTING.md) passed on the target phone, earbuds and watch
- [ ] Loop guard verified (rapid connect/disconnect)

**Play policy (if published)**
- [ ] Companion-device use is genuine: the app manages the linked watch's call behaviour
- [ ] Data safety form: no data collected or shared
- [ ] Clear listing text on the watch-answer handover limitation

**Accessibility**
- [ ] TalkBack pass on all four screens
- [ ] Largest font size: no clipped text
- [ ] Light and dark themes checked

**Build**
- [ ] Unit tests green in CI
- [ ] Release APK signed with the project key (GitHub secret `SCR_KEYSTORE_B64`)
- [ ] Tag `vX.Y.Z` → GitHub release with APK attached
