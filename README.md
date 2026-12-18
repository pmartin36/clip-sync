# Clip Sync

An Android app that uploads the videos you record for YouTube straight to your editing machine, plus `clipsync`, a command for the editing machine that turns phrases you say while recording into markers and backs the projects folder up to an external drive. Turn on YouTube mode, record with the normal camera app, and each clip is copied over SFTP into a per-project folder (`~/Videos/YouTube/<project>` by default). The app needs nothing on the editing machine except `sshd`.

## How it works

- **YouTube mode** marks a recording session. Any video saved to the phone while the mode is on is tagged to the current project. Photos can be tagged too (off by default).
- Tagged clips upload in the background through WorkManager. There is no always-running service. Uploads resume from where they stopped if the connection drops or the phone restarts. A clip deleted from the phone before it uploads is marked failed and doesn't hold up the rest.
- By default uploads wait for Wi-Fi. You can allow mobile data in Settings, or tap "Upload now" once to send the current queue over mobile data.
- The app tries up to two addresses in order, for example a LAN IP first and a Tailscale name as backup.
- The editing machine's host key is trusted on first connection. If it changes later, uploads stop until you review it in Settings.
- The mode turns itself off after a set time with no new recordings (2 hours by default).

## Screens

- **Home screen widget:** start and stop the mode, switch project, and see upload progress.
- **Notification:** shown while the mode is on or uploads are running, with Stop and Change project.
- **Main screen:** the current project's clips by day, showing which are on the phone, uploading, or on the editing machine. Untag, retry, delete a clip from the phone once it's on the editing machine (one at a time or all at once with Free up space), or delete a file from the editing machine.
- **Add clips:** pick older videos or photos from the phone and add them to any project. Clips already in a project are badged and can't be picked again.
- **Settings:** editing machine user, folder, addresses and port; Test connection; this phone's SSH key to copy or share; uploads, battery and phone storage options.

## Requirements

- Android 12 or newer (`minSdk 31`). Developed on a Pixel 10 with Android 17 and the Android 16 emulator.
- An editing machine running an SSH server that you can log into with a key.
- To build: JDK 21 and the Android SDK.

## Build and install

```
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run the tests with:

```
./gradlew testDebugUnitTest
```

The app is installed as a debug APK. It is not on the Play Store.

## Setup

1. Open the app and allow media and notification access.
2. In Settings, enter the username on the editing machine, the projects folder, the address (and an optional backup address) and the SSH port.
3. Copy or share "This phone's key" and add it as one line to `~/.ssh/authorized_keys` on the editing machine.
4. Tap Test connection. It should show the address as reachable and the projects folder as writable.
5. Turn on "Unrestricted battery" in Settings. Without it, Android can hold uploads for over an hour when it decides the app is rarely used.
6. Add the widget to the home screen, pick or create a project, and tap play.

## Spoken markers (editing machine)

Say "clip sync, <what happened>" (or "clip mark" or "mark clip") while recording, then run `clipsync mark` on the editing machine. It writes a `.markers.txt` next to each video with the time and note for each phrase. See [editing-machine/README.md](editing-machine/README.md) for install and usage.

## Backup (editing machine)

`clipsync backup` mirrors `~/Videos/YouTube` to `Videos/YouTube` on an external drive (change either with `clipsync config`), and with `--photos` lists the backed-up clips by recording day and opens Google Photos so you can delete the copies the phone backed up there. See [editing-machine/README.md](editing-machine/README.md).

## Project layout

- `app/src/main/java/dev/clipsync/`: the app. Upload logic, routing and status text are plain Kotlin classes; the screens and widget render their state.
- `app/src/test/`: JVM tests (Robolectric, an in-process SFTP server, WorkManager test driver).
- `editing-machine/`: `clipsync`, the command that runs on the editing machine, and its tests.
- `docs/spec.md`: the product spec. `docs/specs/` has the per-milestone specs, and `docs/mockups/` the HTML mockups the screens follow.
- `.agent_handoffs/`: plans and test evidence from the build pipeline.
