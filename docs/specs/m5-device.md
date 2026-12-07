# Clip Sync milestone 5: recording and standby checks

Milestone 5 of 5 of `docs/spec.md`. It adds no features. It runs the end-to-end recording check and the standby test on the emulator and fixes what they find. Milestones 1 to 4 are built and committed. The real phone is not used by any task; after this milestone the user runs the final check on the phone themselves.

Device: emulator AVD `clip-sync-test` (`system-images;android-36.1;google_apis;x86_64`, Android 16), started with `~/Android/Sdk/emulator/emulator -avd clip-sync-test -no-window -no-audio -no-boot-anim -no-snapshot-save &`, addressed as `adb -s emulator-5554` in every command (a connected phone is never touched), stopped with `adb -s emulator-5554 emu kill`. SSH target: the throwaway user-level `sshd` on 127.0.0.1:2222 with its own config (including `Subsystem sftp`), host key, AuthorizedKeysFile and folder, reached with `adb -s emulator-5554 reverse tcp:2222 tcp:2222`; the user's `~/.ssh` and the system sshd are never touched. Evidence under `.agent_handoffs/<feature>/<task>/evidence/` with the APK sha256 and the emulator image. Every change to the emulator's settings is restored afterwards and the restore is recorded.

## Gate

```
./gradlew testDebugUnitTest assembleDebug
```

## Checks

1. Camera recording: with the mode on and the app not in the foreground (home screen showing), a video recorded with the emulator's own camera app (started with `am start -a android.media.action.VIDEO_CAMERA`, recording started and stopped with `adb shell input`, at least 20 seconds long) is tagged and reaches the sshd without opening Clip Sync: `ClipSyncUpload` log, file on the sshd, sha256 equal on both sides. The MediaStore row of the recording is recorded (`IS_PENDING` during and after recording), and the upload must start only after `IS_PENDING` is 0.
2. Standby test (`docs/spec.md` Verification): on simulated battery (`dumpsys battery unplug`), the app forced into each standby bucket (`am set-standby-bucket dev.clipsync <bucket>`) for active, working_set, frequent and rare, each with Unrestricted battery off and on (`dumpsys deviceidle whitelist +dev.clipsync` / `-dev.clipsync`), and once under forced Doze (`dumpsys deviceidle force-idle`). For each case, whether and when a 50 MB clip uploads after it is saved, from `ClipSyncUpload` log times, with a cap of 60 minutes per case (a case still waiting at 60 minutes is recorded as not uploaded within 60 minutes). Results in a table in the evidence summary. Afterwards: `dumpsys battery reset`, `am set-standby-bucket dev.clipsync active`, `dumpsys deviceidle unforce`, whitelist as before.
3. If the standby results show uploads not happening within 60 minutes in some bucket with Unrestricted battery off, the Settings helper for `Unrestricted battery` and `docs/spec.md` Routing are updated to state the measured behavior; the app's behavior is not changed.

## After this milestone

The user plugs in the Pixel 10 and runs the final check by hand: install the debug APK, add the app's key to the real editing machine (with the user's approval), turn on YouTube mode, record a short clip with the Pixel camera, and confirm it reaches the editing machine.
