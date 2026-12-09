# Clip Sync milestone 3: widget, picker and settings

Milestone 3 of 4 of `docs/spec.md`. It adds the home screen widget, the project picker sheet and the Settings screen, plus the remote operations they need. With it, the app is usable from the home screen without the main screen: start and stop the mode, pick or create a project, see upload status, and configure the editing machine.

Milestones 1 and 2 are built and committed. This milestone uses their classes as they are: `AppGraph`/`AppGraphs`, `PerGraph`, `Commands`/`CommandsGraph`, `CommandActions`, `CommandReceiver`, `StartupSequence`, `NotifyGraph`, `StatusRepository` (`view: Flow<StatusView>`), `StatusCopy`, `Formatters`, `SettingsRepository`, `ProjectName`, `Router` (`connect(): ConnectOutcome`), `RemoteSession`, `RemoteFs`, `ConnectionProbe` (`run(): ProbeResult`), `ForgetHostKey`, `SshIdentity` (`publicKeyLine()`), `ProjectCacheDao`, `Palette`, the debug `DebugStateReceiver`/`DebugConfig`, and the existing stubs `ClipWidget`, `ClipWidgetReceiver`, `WidgetConfigureActivity`, `PickerActivity`, `SettingsActivity` with their manifest entries and `res/xml/clip_widget_info.xml`. Changing milestone 1 or 2 code is allowed only where a task below says so.

Milestone 4 adds the main screen, the gallery, first-run permissions and the standby test. Out of scope here. `MainActivity` stays as it is.

## Gate

```
./gradlew testDebugUnitTest assembleDebug
```

Every existing ownership scan keeps passing (StatusCopy phrases, Formatters, RemotePaths, UploadPolicy reads, give-up setters, Clock, Untag, Mode, ModeScheduler, GoAsync, Notification, background model). New code follows them: status strings and widget/notification labels only from `StatusCopy`; size, time, date and count text only from `Formatters`; `ModeController` only through `Commands`; `.allowMobileData` is read only in `settings/` (already exempt), `data/` and `upload/UploadPolicy.kt`.

Logic lives in plain Kotlin classes with JVM unit tests (Robolectric where a `Context` is needed, `TestSshServer` for SFTP). Compose and Glance code stays a thin rendering of tested state. No new test dependencies are required.

## Colors

One function maps `ColorToken` to a `Palette` color (`WARNING` → Warning, `DANGER` → Danger, `SUCCESS` → Success, `ACCENT` → Accent, `MUTED` → Muted, `TEXT` → Text), used by the widget, picker and Settings. No other file maps tokens to colors.

## Remote operations

`RemoteOps` (package `sftp/`) is the only way screens touch the editing machine. It opens a session through the existing `Router.connect()`, runs one block on a `RemoteFs`, and always closes the session. Each call returns `RemoteResult<T>`: `Ok(value, route)`, `NoRoute`, `HostKeyChanged`, or `Failed(message)` (an exception after connecting). On `Ok` it sets `StatusRepository.setConnection(Connected(route))`; on `NoRoute` it sets `Failed`. It never changes the blocked reason, the retry streak or the give-up state (those belong to the upload engine). Operations: `listProjects()` (refreshes the project cache through `RemoteFs.listProjects`), `createProject(name: ProjectName)`, `listFiles(project)`, `deleteFile(project, name)`.

`AppGraph` gains `remoteOps: RemoteOps` and `connectionProbe: ConnectionProbe`, built from the graph's existing router, connector, settings, project cache, status and clock. `testing/TestAppGraph.kt` gains the same members.

## Commands

`Commands` gains `setAllowMobileData(on)`: writes the setting, then `uploadScheduler.requiredNetworkChanged()`. Screens change the current project only through `Commands.changeProject`, tag photos through `Commands.setTagPhotos`, and auto-off through `Commands.setAutoOffDelay`.

## Widget (Glance, 3x1)

Layout and states as in `docs/mockups/Main.dc.html`, plus state 7 from `docs/spec.md` (Off, clips waiting: Sync button). Left: a round play button (mode off, accent) or red stop button (mode on, `#E5484D`). Middle: line 1 the project name with a chevron, line 2 the `StatusCopy.statusLine` text in its token color, and a thin progress bar while an upload is current. Right: the contextual button, or nothing.

- `StatusCopy` gains `widgetAction(view): WidgetAction` (NONE, UPLOAD_NOW, OPEN_SETTINGS, SYNC): HOST_KEY_CHANGED → OPEN_SETTINGS; PAUSED_MOBILE_DATA → UPLOAD_NOW; mode off with clips waiting → SYNC; otherwise NONE. It also gains `projectLabel(view)` (the project name, or `Choose project` when there is none), `projectHeading()` (`PROJECT`) and `statusColumn(view): StatusColumn` (main text, sub text or none, progress percent or none, recording dot, check mark) per the status column table in `docs/spec.md`. `StatusSnapshot.projectClipCount` (DONE items in the current project, from `TaggedItemDao.countDoneInProject`) feeds the idle `<c> clips` line.
- `WidgetModel.from(view, copy)` (pure, package `widget/`) builds everything the widget renders: mode on/off, project heading and label, the status column, and the status action. Progress is floored to a 10-point step, so the bar moves in 10-point steps.
- Taps: play → `StartModeActivity` (starts the mode, then opens the camera in video mode), except with no current project, where play opens the picker; stop → `STOP_MODE`; project column → picker; status column: UPLOAD_NOW, SYNC → the matching broadcast, OPEN_SETTINGS → Settings, NONE → the main screen; anywhere else on the widget → the main screen. Only `StartModeActivity`, the picker, Settings and the main screen open an activity.
- `WidgetRefresher` (package `widget/`) follows `StatusRepository.view`, maps each value through `WidgetModel.from`, and calls Glance `updateAll` only when the model changes. It is the only caller of `updateAll`/`update` for the widget. `StartupSequence` starts it next to the notification refresher. `ClipWidget.provideGlance` builds its model from the current `status.view` value, so a widget redrawn by the system after a reboot or on placement is correct without the refresher.
- `WidgetConfigureActivity` sets `RESULT_OK` with the widget id, opens Settings and finishes. Placing the widget skips it (`configuration_optional`); long-press reconfigure opens Settings.

## Project picker

`PickerActivity` shows a bottom sheet over whatever is behind it, as in `docs/mockups/Picker.dc.html`; tapping outside or Back finishes it. Manifest entry unchanged (translucent, `excludeFromRecents`, own task affinity).

- Header `Project`, subtitle `Folders in <projects folder>`, gear button opening Settings.
- `New project` field and Create button, enabled only when `ProjectName.parse` accepts the text. Helper `Creates <projects folder>/<name> and switches to it.` with the typed name.
- Create: `RemoteOps.createProject`; on `Ok`, upsert the cache entry (0 clips, now, not pending). On any other result, upsert it with `pendingCreate = true` (the first upload creates the folder). Either way, then `Commands.changeProject(name)` and finish.
- List from `ProjectCacheDao.all()`, most recent first, each `<name>` with `Formatters.clipCount(n) · Formatters.pickerDate(lastModified)`, check mark on the current project. The sheet shows the cache at once and refreshes it with `RemoteOps.listProjects()` on open. Tapping a project calls `Commands.changeProject(name)` and finishes.
- Footer note as in the mockup.
- The list and create field are one composable with an `onPick(ProjectName)` callback and the current selection as a parameter, so milestone 4's gallery can reuse it to pick a target without changing the current project. `PickerState` (plain Kotlin) holds the list, the offline flag, the field text and create enablement, and is unit tested.

## Settings

`SettingsActivity`, as in `docs/mockups/Settings.dc.html`, with a Back button in the app bar. Opened from the picker gear, the notification, the widget status column in the host-key state and widget reconfigure.

- Editing machine: Username, Projects folder (helper `Each subfolder is a project.`).
- Addresses: `IP / hostname` (required) and `Backup IP / hostname (optional)` with helper `Tried when the first doesn't answer, e.g. a Tailscale name.` Stored through `setAddresses` as `[Address("Primary", host)]`, plus `Address("Backup", host)` when the backup is not blank. Existing stored addresses load into the two fields by position. A blank `IP / hostname` shows `IP / hostname is required` and the stored addresses stay as they were. SSH port (1 to 65535; anything else shows `Port must be 1 to 65535` and is not saved). Text fields save when they lose focus and when the screen stops.
- Test connection: saves the fields, runs `ConnectionProbe.run()`, and shows the result card: one row per address by label with a reachable check and latency in ms, or a danger mark with `Not reachable`; `Host key changed` on a key mismatch; `Key not accepted` when authentication failed; `Projects folder writable` with `<n> projects`, or `Projects folder not writable`. Header `Last test · <Formatters.relative>`. A spinner replaces the button text while running.
- Keys: `This phone's key` with helper `Add it to ~/.ssh/authorized_keys on the editing machine once.`, the `publicKeyLine()` in monospace, Copy (clipboard) and Share (`ACTION_SEND` text/plain chooser). `Trusted host key` with helper `Trusted on first connection. Same key on every address.`, the fingerprint or `None yet`, and `Forget host key` (calls `ForgetHostKey`; disabled when none is trusted).
- Uploads: `Allow uploads over mobile data` checkbox with helper `Off: clips wait for Wi-Fi. The widget offers a one-time "Upload now".`, through `Commands.setAllowMobileData`. Battery row `Unrestricted battery` with helper `Keeps uploads prompt. Without it, Android may wait over an hour.`: `On` when `PowerManager.isIgnoringBatteryOptimizations` is true, otherwise a `Turn on` button that sends `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` for `package:dev.clipsync`; re-read on resume.
- YouTube mode: `Tag photos too` checkbox (helper `Off: only videos are tagged while the mode is on.`) through `Commands.setTagPhotos`; `Turn off automatically` select (`30 minutes`, `1 hour`, `2 hours`, `4 hours`, `Never`; helper `After this long with no new recordings.`) through `Commands.setAutoOffDelay`.
- `SettingsState` (plain Kotlin) holds the field values, validation, save mapping (fields to `Settings` writes) and the probe result rows, and is unit tested.

## Debug hooks

`DebugStateReceiver` gains `pinWidget=true`: calls `AppWidgetManager.requestPinAppWidget` for `ClipWidgetReceiver` (the launcher then shows its own add dialog).

## Device verification

Pixel 10, Android 17, `~/Android/Sdk/platform-tools/adb`. SSH target: a throwaway user-level `sshd` on port 2222 with its own config, host key, AuthorizedKeysFile and folder, reached with `adb reverse tcp:2222 tcp:2222`; the user's `~/.ssh` and the system sshd are never touched. Taps are driven with `adb shell input` at coordinates read from `adb shell uiautomator dump`. Screenshots with `adb exec-out screencap -p`. Evidence under `.agent_handoffs/clip-sync-m3-screens/<task>/evidence/`, each screenshot compared against its mockup for copy, layout and state colors, with differences listed.

1. The widget is on the home screen (via `pinWidget=true` and tapping the launcher's add button). Screenshots of each status column state, driven by real uploads to the throwaway sshd and the existing `reason`, `forceGiveUp` and `mode` hooks.
2. Tapping play starts the mode (notification appears, widget turns red) without opening an activity; tapping stop stops it. With no current project, play opens the picker.
3. Tapping the project name opens the picker sheet over the home screen (screenshot), and the main screen does not appear in recents. Creating a project with the sshd up makes the folder on the sshd side and switches the widget to it. With the sshd stopped, creating a project switches to it, and the folder appears with the first upload after the sshd is back.
4. Tapping the widget's status column in the host-key state opens Settings. Widget reconfigure (`am start` of the configure activity with a widget id) opens Settings.
5. Settings screenshot compared with the mockup. Test connection with Primary pointing at the sshd and Backup at an unreachable address shows Primary reachable with latency, Backup not reachable, and the folder writable. Share opens the share sheet (screenshot). `Turn on` opens the system battery dialog (screenshot); the test dismisses it without accepting.
6. Toggling mobile data while an upload waits on Wi-Fi reschedules it (job state from `dumpStatus` before and after).
