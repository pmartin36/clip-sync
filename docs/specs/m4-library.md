# Clip Sync milestone 4: main screen, gallery and first run

Milestone 4 of 5 of `docs/spec.md`. It adds the main screen, the gallery (Add clips), the first-run and permission flow, and fixes the upload queue so one failing clip never holds back the others. Every device check in this milestone runs on the Android emulator. Milestone 5 (`docs/specs/m5-device.md`) holds the recording and standby checks, also on the emulator.

Milestones 1 to 3 are built and committed. This milestone uses their classes as they are: `AppGraph`/`AppGraphs`, `Commands`/`CommandsGraph`, `StatusRepository` (`view: Flow<StatusView>`), `StatusCopy`, `Formatters`, `DayGrouping`, `Thumbnails`, `TokenColors`, `ScreenIntents`, `RemoteOps` (`listFiles`, `deleteFile`), `Untag`, `ManualAdd`, `MediaSource`, `ProjectPickerContent`/`PickerState`/`PickerController`, `SettingsRepository`, `TaggedItemDao`, `ExclusionDao`, `ProjectCacheDao`, `UploadEngine`, the debug `DebugStateReceiver`, and the existing stubs `ui/MainActivity.kt` and `gallery/GalleryActivity.kt` with their manifest entries. Changing milestone 1 to 3 code is allowed only where a task below says so.

## Gate

```
./gradlew testDebugUnitTest assembleDebug
```

Every existing ownership scan keeps passing (StatusCopy phrases, Formatters, RemotePaths, UploadPolicy reads, give-up setters, Clock, Untag, Mode, ModeScheduler, GoAsync, Notification, background model, screen settings, ScreenIntents, SettingsCopy, token colors). New code follows them: status strings, row labels and pill text only from `StatusCopy`; size, time, date, duration and count text only from `Formatters`; day groups only from `DayGrouping`; token colors only through `TokenColors`; the mode, project, sync, untag and retry only through `Commands`; the editing machine only through `RemoteOps`; activity intents only from `ScreenIntents`.

Logic lives in plain Kotlin classes with JVM unit tests (Robolectric where a `Context` is needed, `TestSshServer` for SFTP). Compose code stays a thin rendering of tested state. No new test dependencies are required.

## Upload queue fix

Open defect D6 (`docs/open-defects.md`): `UploadEngine.process` returns `FAILED_ATTEMPT` at the first item that fails, so a clip whose source was deleted from the phone blocks every newer clip until it reaches 5 attempts.

- A failed item no longer ends the run. The engine records the failed attempt, skips that item for the rest of the run, and goes on to the next queued item. The run ends `FAILED_ATTEMPT` (retry with backoff) only when at least one item failed and no queued item is left that it has not tried in this run.
- A source that no longer exists (the MediaStore row is gone, or opening the content URI throws `FileNotFoundException`) marks the item FAILED at once (attempts 5, `lastError` `source deleted from phone`), with no retries. Its row on the main screen shows `Failed · tap to retry` like any other failure; Retry resets it and the next run fails it again the same way.
- `UploadEngine` and its tests are the only files changed for this; `docs/open-defects.md` drops D6.

## Commands

`Commands` gains `untag(itemId): UntagResult` (through the existing `Untag.untag`) and `retry(itemId)`: `TaggedItemDao.resetAttempts(itemId)`, then `uploadScheduler.syncNow()`. Screens untag, retry and sync only through `Commands`.

## Main screen

`MainActivity`, as in `docs/mockups/Home.dc.html`. Launcher activity; the notification body tap already opens it.

- App bar `Clip Sync` with a gear opening Settings (`ScreenIntents.settings`).
- Mode card: the widget's row at a larger size, as in `docs/spec.md` Main screen: gradient play/stop calling `Commands.startMode`/`stopMode` (with no current project, play opens the picker), `PROJECT` label over the project name with chevron (opens the picker, `ScreenIntents.picker`, text from `StatusCopy.projectLabel`), divider, and the `StatusCopy.statusColumn` column. Tapping the status column runs Sync (`Commands.syncNow`) when items are pending and no upload is running, Upload now on PAUSED_MOBILE_DATA, and opens Settings on HOST_KEY_CHANGED. The connection status from `StatusCopy.pill` sits in the app bar beside the gear, as a dot and text.
- `In this project` header with `<projects folder>/<project> · <n> files · <size> (<size> on phone)` (count and total size of the merged list, and the size of the clips not marked phoneDeleted, `none on phone` when zero; sizes from `Formatters`), with a `Free up space` button while `LibraryHeader.freeableCount` is above zero.
- Merged list of the current project, grouped by day with `DayGrouping` (newest first):
  - Local rows from `TaggedItemDao.byProject(project)`: thumbnail from `Thumbnails` with the duration overlay for videos, name, `<size> · <time>`, and the `StatusCopy` row label in its color (`Queued`, `Uploading <pct>% · <route>` with a progress bar and the highlighted row fill `#1A1E24`, `On editing machine`, `Failed · tap to retry`). Tapping a Failed row calls `Commands.retry`.
  - Remote rows from `RemoteOps.listFiles(project)`. A remote file whose name and size match a local item merges into that row (the local row is shown, state as stored). Other remote files show a file icon and `Only on editing machine`. `.part` files are ignored. A remote file's day group is its modified time.
  - `LibraryModel` (plain Kotlin, package `ui/`) builds the header and the grouped rows from the local items, the remote listing (or none), the status view and the settings, and is unit tested. It is the only place the merge happens.
  - The listing refreshes when the screen resumes, on pull-to-refresh, and when an item of this project becomes DONE. While a refresh fails (`NoRoute`, `HostKeyChanged`, `Failed`), local rows only are shown with the note `Editing machine not reachable · last listed <Formatters.relative>` (or `Editing machine not reachable` when never listed). The note string lives in `StatusCopy`.
- Row overflow menu: `Untag` (local rows) through `Commands.untag`; `Retry` (Failed rows) through `Commands.retry`; `Delete from editing machine` (any row with a remote file) behind a dialog `Delete <name> from the editing machine?` with `Delete` and `Cancel`, through `RemoteOps.deleteFile`, then a refresh; `Delete from phone` on clips that `PhoneDeletion.eligible` accepts. `PhoneDeletion.eligible` is the only rule for which phone copies may be deleted, used by the row actions, the header count and the fresh check before every delete (see `docs/spec.md` Main screen).
- `Add clips` gradient button opens the gallery (`ScreenIntents.gallery`, added to `ScreenIntents`).

## Gallery (Add clips)

`GalleryActivity`. No mockup exists; the layout follows the Android photo picker and Google Photos grid conventions in the app's dark palette:

- App bar with Back and the target project button (project name and chevron, default the current project). Tapping it opens a bottom sheet with `ProjectPickerContent`, whose `onPick` sets the target for this screen only, and whose `onCreate` creates the project through the same path as the picker (remote create or pending create) and sets it as the target. Neither changes the current project.
- Filter row: `Videos` checkbox (default on), `Photos` checkbox (default off), `Hide synced` switch (hides items tagged to any project).
- Grid: 3 columns of square thumbnails with 2 dp gaps, newest first, grouped by day with `DayGrouping`; each day header has a `Select all` text button (`Clear` when every item of that day is selected). Videos show their duration at the bottom right. A selected tile shows an accent check circle at the top left and an accent 3 dp border. Badges at the bottom left: `in this project` (check icon) when tagged to the target project, `in <other project>` when tagged to another.
- Bottom button `Add <n> to <target project>`, hidden with nothing selected; it calls `ManualAdd.add(selection, target)` (removes exclusions, queues, manual sync) and finishes.
- `MediaSource` gains `all(includeVideos, includePhotos): List<MediaItem>` (newest first), implemented in `MediaStoreSource`. `GalleryState` (plain Kotlin, package `gallery/`) holds the filters, the selection, the target and the badges, and is unit tested. All gallery strings live in `gallery/GalleryCopy.kt`.

## Permissions and first run

- On every `MainActivity` start, `FirstRun` (plain Kotlin, package `ui/`) decides what to ask for, in this order: media access (`READ_MEDIA_VIDEO` and `READ_MEDIA_IMAGES` together), then `POST_NOTIFICATIONS`. Each is requested once per install through the activity result API; a denial is remembered (DataStore) and not asked again on later starts.
- After the permission requests, with no addresses configured, the main screen opens Settings once per process.
- Partial media access (only `READ_MEDIA_VISUAL_USER_SELECTED` granted): a warning banner at the top of the main screen, `Full media access is needed to tag clips automatically.` with a `Allow all` button that requests media access again. Media access fully denied: the same banner with `Media access is needed to tag clips.` and `Open settings` (app details settings).

No new debug hooks. Device runs make remote-only files by writing them straight into the throwaway sshd's projects folder.

## Device verification

Emulator AVD `clip-sync-test` (`system-images;android-36.1;google_apis;x86_64`, Android 16, Pixel launcher), started with `~/Android/Sdk/emulator/emulator -avd clip-sync-test -no-window -no-audio -no-boot-anim -no-snapshot-save &`, addressed as `adb -s emulator-5554` in every command (a connected phone is never touched), stopped with `adb -s emulator-5554 emu kill`. Wait for `sys.boot_completed=1`. SSH target: the throwaway user-level `sshd` on 127.0.0.1:2222 with its own config (including `Subsystem sftp`), host key, AuthorizedKeysFile and folder, reached with `adb -s emulator-5554 reverse tcp:2222 tcp:2222`. Test clips are made with `ffmpeg` (testsrc), pushed to `/sdcard/DCIM/Camera/` and scanned with `content call --uri content://media --method scan_volume --arg external_primary`. Taps with `adb shell input` at coordinates from `uiautomator dump`; screenshots with `adb exec-out screencap -p`. Evidence under `.agent_handoffs/<feature>/<task>/evidence/` with the APK sha256 and the emulator image, each screenshot compared against its mockup for copy, layout and state colors, differences listed.

1. Fresh install (`pm clear`, no grants): first start asks for media access, then notifications; after both are granted with no addresses, Settings opens. Denying notifications and restarting does not ask again. Granting only selected photos shows the partial-access banner (screenshot).
2. Main screen with a project holding a Queued, an Uploading, a done and a Failed local item, plus two remote-only files created in the sshd folder: screenshot compared with Home.dc.html. The uploading row moves and the pill reads `Connected · Primary`.
3. Tapping the Failed row turns it to Queued, and it uploads. Untag from the menu removes a row. Delete from editing machine, after the dialog, removes the remote file from the sshd folder and the row.
4. With the sshd stopped, the screen shows local rows and the not-reachable note; pull-to-refresh after it is back shows the remote rows.
5. Gallery: grid screenshot with day groups, badges and a selection; changing the target to another project leaves the widget's project unchanged; `Add 2 to <target>` queues both and they reach the sshd under the target folder.
6. Queue fix: a queued clip whose source file is deleted (`rm` and rescan) is marked Failed at once, and a newer clip queued behind it uploads in the same run (`ClipSyncUpload` log times).
