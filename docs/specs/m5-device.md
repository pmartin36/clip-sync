# Clip Sync milestone 5: real phone checks

Milestone 5 of 5 of `docs/spec.md`. It adds no features. It runs the checks that need the real phone and fixes what they find. Milestones 1 to 4 are built and committed.

Device: Pixel 10 (`PIXEL_SERIAL`), Android 17, `~/Android/Sdk/platform-tools/adb -s PIXEL_SERIAL`. The phone must be plugged in and unlocked before a task that uses it starts. SSH target: the throwaway user-level `sshd` on port 2222 with its own config, host key, AuthorizedKeysFile and folder, reached with `adb reverse tcp:2222 tcp:2222`; the user's `~/.ssh` and the system sshd are never touched. Evidence under `.agent_handoffs/<feature>/<task>/evidence/` with the APK sha256. Every change to the phone's settings is restored afterwards and the restore is recorded.

## Gate

```
./gradlew testDebugUnitTest assembleDebug
```

## Checks

1. Camera recording: with the mode on and the app not in the foreground, a clip recorded with the Pixel camera app is tagged and reaches the sshd without opening the app (`ClipSyncUpload` log, file on the sshd, sha256 equal on both sides).
2. Standby test (`docs/spec.md` Verification): on battery (`adb shell dumpsys battery unplug`), the app forced into each standby bucket (`am set-standby-bucket dev.clipsync <bucket>`) for active, working_set, frequent and rare, each with Unrestricted battery off and on, and once under forced Doze (`dumpsys deviceidle force-idle`). For each case, whether and when a 50 MB clip uploads after it is saved, from `ClipSyncUpload` log times. Results in a table in the evidence summary. The device is restored afterwards (`dumpsys battery reset`, `am set-standby-bucket dev.clipsync active`, `dumpsys deviceidle unforce`, battery optimization as before).
3. Screen pass on Android 17: main screen, gallery, picker, Settings and the widget states 1 to 7 on the Pixel launcher, screenshots compared against the emulator evidence of milestones 3 and 4 and the mockups; any difference that is not the font or the status bar is listed and fixed.
4. First run on the phone: fresh install asks for media access and notifications, then opens Settings with no addresses.
