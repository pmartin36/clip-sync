# Clip Sync milestone 2: background

Milestone 2 of 3 of `docs/spec.md`. It turns milestone 1's logic into a working app in the background: the production object graph, WorkManager jobs for uploads, new-clip detection and auto-off, the ongoing notification, the command receiver that widget and notification buttons talk to, and app start. It ends with real uploads from the Pixel 10 to this machine without opening the app.

Milestone 1 is built and committed (`d4ffe2c`, `f766af8`, `d915659`). This milestone uses its classes as they are: `ModeController`, `Reconciler`, `UploadEngine` (`run(network, isStopped): RunResult`, `evaluateEligibility(network)`), `Router`, `SshIdentity`, `ForgetHostKey`, `Untag`, `ManualAdd`, `StatusRepository`, `StatusCopy`, `SettingsRepository`, `MediaStoreSource`, `MediaStoreQuery.triggerUris(tagPhotos)`, `UploadPolicy.requiredNetwork(settings)`, `Backoff.delaySeconds(n)`, `DataGraph`, and the interfaces `UploadScheduler`, `SyncStateSource`, `NetworkState`, `UploadLogger`, `Clock`. Changing milestone 1 code is allowed only where a task below says so.

Milestones 3 and 4 add the widget UI, the screens and the standby test. Out of scope here, except the command receiver the widget will use.

## Gate

```
./gradlew testDebugUnitTest assembleDebug
```

Every milestone 1 ownership scan keeps passing (StatusCopy strings, Formatters, RemotePaths, UploadPolicy reads and NetworkType/metered references, Untag, give-up setters, Clock). New code follows them: `work/AndroidNetworkState.kt` is the only file that reads metered state, `work/NetworkConstraint.kt` the only file that names `NetworkType.UNMETERED`/`CONNECTED`, and no file outside `upload/UploadPolicy.kt`, `data/` and `settings/` reads `.allowMobileData` or `.uploadNowActive`.

## Production object graph

One `AppGraph` (in `app/AppGraph.kt`) builds the milestone 1 objects and the upload scheduler once, lazily, from `DataGraph` and the application context: repositories, DAOs, `MediaStoreSource`, `SshIdentity` (key file in app-private storage), `Router`, `UploadEngine` (logcat logger, real clock), `Reconciler`, `ModeController`, `Untag`, `ManualAdd`, `ForgetHostKey`, `StatusRepository`, `StatusCopy`, and the WorkManager-backed `UploadScheduler`, `SyncStateSource` and `NetworkState` (obtained through factories in `work/`, so `AppGraph` never imports `androidx.work`). Objects added by later tasks (mode scheduling, `Commands`, the notification refresher) are cached in small holders in their own packages that read from `AppGraph`. Workers, receivers and app start get everything from these. Tests can install a replacement graph.

## Background model

- No `Service` subclass, no foreground service, no `startForegroundService`, no `setForeground`. Every `androidx.work` import lives in package `work/`.
- All uploads run in one unique WorkManager job, `clip-sync-upload` (constant in `work/WorkNames.kt`; the only literal). A process-wide lock in front of `UploadEngine.run` (`EngineRunner`) guards the moment a run is replaced.
- Upload requests use these policies against the current state of `clip-sync-upload` (NONE, WAITING = enqueued or blocked, RUNNING). In every RUNNING case the request does not touch WorkManager; it sets a process-wide follow-up flag, and the running worker, when it finishes, queues exactly one follow-up built with the settings current at that moment (so an Upload now or mobile-data change made during a run reaches the next run). Once the worker has taken the flag as its final step, a late request goes straight to WorkManager instead, so none is lost:
  - new work (`requestUpload`): NONE → enqueue; WAITING → keep; RUNNING → follow-up flag.
  - manual Sync (`syncNow`): NONE → enqueue expedited (falls back to a normal request when out of quota); WAITING → replace with an expedited request that starts now; RUNNING → follow-up flag. Never cancels a running upload. Clears the give-up state.
  - network rule changed (`requiredNetworkChanged`): NONE → enqueue; WAITING → replace with the new network constraint; RUNNING → follow-up flag.
  - Every request first calls `UploadEngine.evaluateEligibility(network)` so PAUSED_MOBILE_DATA appears even while the job waits on its constraint.
  - Every request carries the network constraint from `UploadPolicy.requiredNetwork(settings)` (ANY → connected, UNMETERED → unmetered).
- `stopSync()` cancels `clip-sync-upload` when the mode is off; the engine stops cooperatively and the `.part` stays.
- The upload worker reconciles, then runs the engine, then decides the follow-up (if the follow-up flag was set during the run, it queues one immediate follow-up instead of giving up or waiting):
  - DONE_ALL: nothing.
  - NO_ROUTE: mode on → follow-up after `Backoff.delaySeconds(retryStreak)` and the streak increases; mode off → if 10 minutes have passed since the later of `noRouteSince` and the end of the last session, mark given up and schedule nothing, else follow-up after the backoff delay. The give-up therefore lands at the first run after the 10-minute mark; its timing follows JobScheduler (see `docs/spec.md`, Routing).
  - FAILED_ATTEMPT (either mode, never gives up): follow-up after `Backoff.delaySeconds(a - 1)` where `a` is the highest `attempts` among QUEUED items, giving 30 s, 60 s, 120 s, ... up to the 5-attempt limit.
  - NO_NETWORK or PAUSED: follow-up with no delay carrying the network constraint (WorkManager waits for the network).
  - HOST_KEY_CHANGED: nothing.
  - INTERRUPTED: `Result.retry()`.
  - Engine busy (lock held): `Result.retry()`.
- New clips: while the mode is on, a one-shot WorkManager request on unique work `clip-sync-media` with content-URI triggers from `MediaStoreQuery.triggerUris(tagPhotos)` (update delay 5 s, max delay 30 s). Each run reconciles; if it inserted anything it calls `requestUpload()` and re-arms auto-off for the moved deadline; while the mode is still on it re-enqueues itself.
- Auto-off: unique delayed work `clip-sync-autooff` at the current deadline. When it fires it enforces auto-off; if the mode is still on (the deadline moved), it re-arms for the new deadline. Changing the auto-off setting, the tag-photos setting or the project re-arms or replaces these jobs through `Commands`.
- WorkManager persists jobs across reboots and process death.

## Commands

`Commands` (application-scoped) is the only caller of `ModeController` mutators and the only place mode-side jobs are scheduled. Operations: start mode, stop mode, untag last, sync now, stop sync, upload now (sets `uploadNowActive`, then `requiredNetworkChanged`), change project, set tag photos, set auto-off delay, enforce auto-off, app start. Start mode with no current project returns NO_PROJECT and does nothing else. Every mode-changing operation first enforces auto-off (so a passed deadline closes the session with its stop side effects before anything else happens). Stop's side effects (cancel the mode jobs, request an upload of pending items) run only when a session was actually closed, so a second stop or a stop racing auto-off does nothing twice. Only `Commands` and the new-clip trigger worker call `ModeScheduler`.

`CommandReceiver` (not exported) maps intent actions to these operations using `goAsync()` and `ClipSyncApp.appScope`. Actions: `dev.clipsync.action.START_MODE`, `STOP_MODE`, `SYNC`, `STOP_SYNC`, `UNTAG_LAST`, `UPLOAD_NOW`. No action opens an activity.

## Notification

One notification, id 1, posted and removed only by a `NotificationRefresher` that follows `StatusRepository.view` and uses only `StatusCopy` for title, text, actions and labels. It is shown when the mode is on, or when the mode is off and an upload run is RUNNING; otherwise removed. Ongoing, small icon `ic_stat_clip`, progress bar while uploading, body tap opens the main screen, actions:

- Stop, Untag last, Upload now, Stop sync: broadcasts to `CommandReceiver`.
- Change project: opens the picker.
- Open settings: opens Settings.

Progress-only changes post at most once per second; state changes post at once. Channel id `clip_sync_status`. Layout as in `docs/mockups/Notification.dc.html`.

## App start

`ClipSyncApp.onCreate`: create the channel, ensure the SSH key pair, start the notification refresher, then reconcile to completion and only afterwards run `Commands.onAppStart()` (enforce auto-off without requesting an upload, then re-arm the mode-side jobs when the mode is on). App start never requests an upload by itself; pending items wait for their existing job or a user action. There is no boot receiver; WorkManager restores its jobs.

## Debug hooks

Debug builds only. `DebugStateReceiver` (`dev.clipsync.debug.SET_STATE`, exported in the debug manifest) accepts:

- `cfgUser`, `cfgPort`, `cfgFolder`, `cfgAddrLabel`, `cfgAddrHost` (comma lists), `cfgProject`: write settings, the project through `ProjectName.parse`.
- `dumpKey=true`: log `PUBKEY <openssh line>` to logcat tag `ClipSyncDebug`.
- `mode=on|off`, `sync=true`: call the matching `Commands` operation.
- `reason=<BlockedReason>`, `failNewest=true`, `forceGiveUp=true`: force states for screenshots (`forceGiveUp` calls `markGaveUp()`).
- `dumpStatus=true`: log the current `StatusCopy.statusLine` text and the upload job state to logcat tag `ClipSyncDebug` (how the device checks read the status before the screens exist).

## Device verification

Pixel 10, Android 17, `~/Android/Sdk/platform-tools/adb`. SSH target: a throwaway user-level `sshd` on port 2222 with a temp config, host key and AuthorizedKeysFile, reached from the phone with `adb reverse tcp:2222 tcp:2222`; the user's own `~/.ssh` and system sshd are never touched. Evidence saved under `.agent_handoffs/clip-sync-m2-background/<task>/evidence/`. With the app never opened after setup:

1. `mode=on` shows the notification `YouTube mode on · <project>` with Stop, Untag last, Change project.
2. A clip recorded with the camera app (driven over adb) is tagged after it finishes saving and uploads by itself; a 50 MB pushed clip does the same. Evidence: `ClipSyncUpload` log lines and the file in the sshd folder.
3. Killing the process during a 500 MB upload (`adb shell run-as dev.clipsync kill -9 <pid>`, pid changes) is followed by WorkManager rerunning the work and the same file reaching full size, resuming rather than restarting (log shows the offset).
4. `sync=true` during a running upload does not restart it and a follow-up runs after it.
5. Mode off with the sshd stopped, and the app not deferred by Android (Unrestricted battery on, or `am set-standby-bucket dev.clipsync active`, recorded before the step): at the first upload run after the 10-minute mark, no later than 15 minutes after the mode stopped, the status line is `<n> clips waiting · tap to sync` and no further runs are scheduled.
6. The notification's Stop action stops the mode without opening any activity.
7. After `adb reboot` with a queued item and the sshd reachable, and the phone unlocked once by the user (the app is not direct-boot aware, so nothing runs before the first unlock), the item uploads without opening the app.
8. Notification screenshots for mode on uploading, mode on waiting, and finishing uploads with the mode off, compared against the mockup.
