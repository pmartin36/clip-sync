# Clip Sync milestone 1: core

Milestone 1 of 3 of `docs/spec.md`. It builds the project scaffold and every piece of pure logic: data, status text, SSH routing, the upload engine, YouTube mode and tagging logic, and the MediaStore adapter. Everything here is driven by JVM tests through interfaces; nothing schedules work, posts notifications or shows UI.

Milestone 2 (`m2-background.md`) adds WorkManager jobs, the production object graph that wires these pieces together, commands, the notification and app start. Milestone 3 (`m3-screens.md`) adds the widget and all screens. Requirements of those milestones are out of scope here, except where this file names an interface they will implement.

Mockups for reference: `docs/mockups/*.dc.html`. Status copy and colors below come from them.

## Platform and stack

- Kotlin, Jetpack Compose (Material 3), Jetpack Glance, Room, DataStore, WorkManager, SSHJ. Only Room, DataStore and SSHJ are exercised in this milestone; the others are declared so later milestones inherit the dependency set.
- `minSdk 31`, `compileSdk 36`, `targetSdk 36`. Application id `dev.clipsync`.
- Gradle wrapper checked in. Android SDK at `~/Android/Sdk` (write `local.properties` with `sdk.dir`, gitignored). JDK 21 is installed. No system Gradle: bootstrap the wrapper by downloading a Gradle distribution into a temp dir.
- Dark theme only. Palette: background `#121417`, surface `#1C1F23`, text `#ECEEF0`, muted `#A3AAB2`, border `#3A3F46`, accent `#8AB0FF` (text on accent `#0E1420`), record red `#E5484D`, success `#5FD38D`, warning `#F5B971`, danger `#FF8A80`.
- App is sideloaded (debug APK).

## Gate

```
./gradlew testDebugUnitTest assembleDebug
```

Business logic lives in plain Kotlin classes with JVM unit tests. SFTP behavior is tested against an in-process Apache MINA SSHD server with a temp directory as its filesystem root.

## Scaffold and manifest

- The app's own main manifest declares exactly these permissions: INTERNET, ACCESS_NETWORK_STATE, READ_MEDIA_VIDEO, READ_MEDIA_IMAGES, READ_MEDIA_VISUAL_USER_SELECTED, POST_NOTIFICATIONS, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS. No FOREGROUND_SERVICE permissions, no RECEIVE_BOOT_COMPLETED of its own, no `<service>` element.
- Component stubs that later milestones fill: MainActivity (launcher), SettingsActivity, PickerActivity (translucent theme, `excludeFromRecents`, its own `taskAffinity`), GalleryActivity, WidgetConfigureActivity (`exported="true"`, `APPWIDGET_CONFIGURE` intent filter), `CommandReceiver` (`exported="false"`), the Glance widget receiver with widget info (4x1, `widgetFeatures="reconfigurable|configuration_optional"`, configure = WidgetConfigureActivity), and the Application class `ClipSyncApp` exposing a process-wide `appScope`.
- Debug-only manifest declares a `dev.clipsync.debug.SET_STATE` receiver stub.
- Theme tokens for the palette above; monochrome status-bar vector `ic_stat_clip` from the Notification mockup.

## Data model

- **Settings** (DataStore file `clip_sync_settings`): username (""), projects folder (`~/Videos/YouTube`), port (22), ordered address list (label + host, default empty), allowMobileData (false), tagPhotos (false), autoOffDelay (30 min, 1 h, 2 h default, 4 h, never), currentProject (`ProjectName?`), trustedHostKeyFingerprint (nullable), uploadNowActive (false).
- **Session** (Room): id, project, startedAt, endedAt (nullable while active).
- **TaggedItem** (Room): mediaStoreId (unique), contentUri, displayName, sizeBytes, dateAddedMillis, mimeType, durationMs (nullable), project, sessionId (nullable for manual adds), state (QUEUED, UPLOADING, DONE, FAILED), bytesUploaded, attempts, lastError (nullable), uploadedAt (nullable), routeUsed (nullable).
- **Exclusion** (Room): mediaStoreId.
- **ProjectCache** (Room): name, fileCount, lastModified, refreshedAt, pendingCreate. `replaceAll` keeps pendingCreate rows absent from the new list.
- **Status** (DataStore file `clip_sync_status`): blocked reason (NONE, NO_ROUTE, PAUSED_MOBILE_DATA, HOST_KEY_CHANGED), retry streak, `noRouteSince` (nullable time), `gaveUp`. `gaveUp` and `noRouteSince` are only ever cleared together, through one call `resetGiveUp()`.

### Persistence API

All DAO methods live in one `Daos.kt`:

- SessionDao: `insert`, `close(id, endedAt)`, `active()`, `activeFlow()`, `byProject`, `all`.
- TaggedItemDao: `insertIgnore` (ignore on mediaStoreId conflict), `byId`, `byMediaStoreId`, `byMediaStoreIds`, `byProject` (Flow), `nextQueued` (oldest QUEUED by dateAddedMillis), `newestInSession`, `newest`, `newestQueued`, `countInSession` (Flow), `lastTagMillisInSession`, `updateState`, `updateProgress`, `markFailedAttempt` (FAILED at 5 attempts), `markDone`, `resetAttempts`, `delete`, `countByState` (Flow), `hasPending` (QUEUED, UPLOADING, or FAILED with attempts < 5).
- ExclusionDao: `insert(mediaStoreId)`, `delete`, `contains`, `all`.
- ProjectCacheDao: `replaceAll`, `upsert`, `all` (Flow).

## Interfaces for milestone 2

- `UploadScheduler { requestUpload(); syncNow(); requiredNetworkChanged(); stopSync() }`: how logic in this milestone asks for uploads. Implemented with WorkManager in milestone 2; faked in this milestone's tests.
- `SyncStateSource { state: Flow<SyncRunState> }` with `SyncRunState { NONE, WAITING, RUNNING }`.
- `MediaSource` and `SourceReader`: implemented in this milestone by the MediaStore adapter.
- `NetworkState { isMetered(); isConnected() }`: implemented in milestone 2.
- `Clock { now(): Long }`: the single time source for every component in this milestone, with a system implementation and a fake for tests.

## Status copy

All user-visible status strings come from one `StatusCopy` object. No other file builds them. Inputs: mode on/off, blocked reason, session tagged count, pending count, failed count, current upload (displayName, percent, route), project, session start time, last connection result (not yet, connected with route, failed), sync run state, gaveUp. Separators are U+00B7 `·`.

Status line, first matching rule wins:

| Condition | Text | Color |
|---|---|---|
| HOST_KEY_CHANGED | `Uploads stopped · host key changed` | danger |
| PAUSED_MOBILE_DATA | `<m> clips paused · on mobile data` | warning |
| mode on, uploading | `<n> tagged · uploading <pct>% · <route>` | accent |
| mode off, uploading | `<m> left · <pct>% · <route>` | accent |
| mode on, NO_ROUTE | `<n> tagged · waiting for connection` | warning |
| mode off, pending, gaveUp or no upload job | `<m> clips waiting · tap to sync` | warning |
| mode off, NO_ROUTE | `<m> left · waiting for connection` | warning |
| mode on, pending, not uploading | `<n> tagged · <m> queued` | muted |
| mode off, pending, not uploading | `<m> queued` | muted |
| only FAILED items at the attempt limit remain | on `<n> tagged · <k> failed`, off `<k> failed` | danger |
| mode on, nothing pending | `<n> tagged · all uploaded` | muted |
| mode off, nothing pending | `All clips uploaded` | muted |

`<n>` = items tagged in the active session, `<m>` = pending items (QUEUED + UPLOADING + FAILED below the attempt limit), `<k>` = FAILED items at the attempt limit. Both counts come from DAO count flows.

- Mode card: on `Recording since HH:mm · <n> tagged`; off = status line.
- Notification is shown when the mode is on, or the mode is off and an upload is running. Title: HOST_KEY_CHANGED with the mode on `Uploads stopped · <project>`; mode on `YouTube mode on · <project>`; mode off running `Finishing uploads · <project>`. Text: HOST_KEY_CHANGED `Host key changed. Open settings to review.`; mode on uploading `<n> tagged · uploading <displayName> · <pct>% · <route>`; otherwise the status line. Actions: mode on HOST_KEY_CHANGED [Open settings, Stop]; mode on PAUSED_MOBILE_DATA [Stop, Untag last, Upload now]; mode on otherwise [Stop, Untag last, Change project]; mode off running [Stop sync].
- Connection pill (blocked reason wins, precedence HOST_KEY_CHANGED > PAUSED_MOBILE_DATA > NO_ROUTE): `Host key changed`, `Paused · mobile data`, `Waiting for connection`; else `Connected · <route>`, `Not connected` (last attempt failed), `Not connected yet`.
- Row labels: `Queued`, `Uploading <pct>% · <route>` (accent), `On editing machine` (success), `Failed · tap to retry` (danger), `Only on editing machine`.
- `offline` = blocked reason NO_ROUTE or last connection failed.

## Project names

`ProjectName` is a value class whose only construction path is `ProjectName.parse(raw)`, which trims and rejects empty or blank names, names containing `/`, and `.` or `..`. Every API that creates or selects a project takes `ProjectName`.

## Formatting

One `Formatters` object owns UI strings for sizes (`48 KB`, `8.2 MB`, `640 MB`, `1.1 GB`), 24-hour times (`14:41`), durations (`1:18`, `1:02:03`), day labels (`Today`, `Dec 3`), picker dates (`today`, `Dec 3`), clip counts (`1 clip`, `12 clips`) and relative times (`just now`, `5 min ago`), plus day grouping newest first.

## SSH identity and host keys

- `ensureKeyPair()` generates an ed25519 key pair if none exists, stores the private key in app-private storage, and exposes the public key as one OpenSSH line with comment `clip-sync`.
- Connections authenticate as the Settings username on the Settings port with that key.
- Trust on first use: the first successful connection stores the host key's `SHA256:` fingerprint; later connections on any address must present it. A mismatching key makes that address unreachable. If every address that answered mismatched, the result is HOST_KEY_CHANGED.
- Forget host key clears the fingerprint, sets the blocked reason to NONE, and calls `UploadScheduler.requestUpload()` when items are pending.

## Routing

- Try addresses in configured order, 2 s connect timeout each; use the first that answers with the trusted key (or any key when none is trusted). Report the route by its label.
- No answering address → NO_ROUTE.

## Upload eligibility

`UploadPolicy` is the only place that decides eligibility:

- `decide(settings, network)`: ALLOWED when connected and (unmetered, or allowMobileData, or uploadNowActive); PAUSED_MOBILE_DATA when connected and metered without permission; NO_NETWORK when not connected.
- `requiredNetwork(settings)`: ANY when allowMobileData or uploadNowActive, else UNMETERED.
- `UploadEngine.evaluateEligibility(network)` persists the result, only when items are pending, by these rules: it never replaces HOST_KEY_CHANGED; PAUSED_MOBILE_DATA sets PAUSED_MOBILE_DATA; NO_NETWORK sets NO_ROUTE; ALLOWED clears PAUSED_MOBILE_DATA to NONE and leaves NO_ROUTE as it is (only a successful connection clears NO_ROUTE).

## Upload engine

`UploadEngine.run(network, isStopped): RunResult` with results DONE_ALL, NO_ROUTE, NO_NETWORK, HOST_KEY_CHANGED, PAUSED, FAILED_ATTEMPT, INTERRUPTED. Order inside a run:

1. Reset every UPLOADING row to QUEUED (one DAO call) (a previous run was interrupted). This happens before anything else, so it also happens on runs that end PAUSED or NO_NETWORK.
2. Evaluate eligibility; return PAUSED or NO_NETWORK without connecting when not allowed.
3. Connect through the router. NO_ROUTE → blocked NO_ROUTE, items stay QUEUED. HOST_KEY_CHANGED → blocked HOST_KEY_CHANGED, stop. A successful connection sets blocked NONE, resets the retry streak, and calls `resetGiveUp()`.
4. Process the queue oldest first, one file at a time, until nothing is QUEUED:
   - An item whose source still has `IS_PENDING = 1` is skipped for this pass (left QUEUED); the next item proceeds. After a pass in which only pending items remain, the engine re-checks every 5 s, still honoring `isStopped`, for up to 2 minutes, then returns DONE_ALL with them left QUEUED (the next trigger or run picks them up).
   - Mark the item UPLOADING. mkdirs the project directory. If the final file exists with the same size, mark DONE without uploading. Otherwise write `<displayName>.part`, resuming by appending from its current size; rename to the final name when the sizes match; then mark DONE with uploadedAt and routeUsed.
   - Persist bytesUploaded after every chunk and report progress `setProgress(bytesUploaded, totalBytes)`.
   - Between chunks (at least every 4 MB) and immediately before the rename, re-read the item's row. If it is gone (untagged), stop, delete the remote `.part`, and do not rename.
   - Check `isStopped` between chunks; when it is true, stop and return INTERRUPTED, leaving the item UPLOADING with its `.part`.
   - A transfer failure calls `markFailedAttempt` and returns FAILED_ATTEMPT.
5. When nothing is pending at the end, set uploadNowActive false.

- Log `UPLOAD_START <id> <bytes> offset=<resumeOffset>` and `UPLOAD_DONE <id> <bytes> <ms>` to logcat tag `ClipSyncUpload` through an injectable logger.
- `Backoff.delaySeconds(n)` = 30 × 2^n, capped at 300. Milestone 2 uses it with the retry streak for NO_ROUTE and with the item's attempt count for FAILED_ATTEMPT.

## Remote filesystem

- `RemotePaths` is the only builder of remote paths: project directory, final file and `.part` path with `~` expanded to the SFTP home, a display form `<projects folder>/<name>` unexpanded, and `isPart(name)`.
- `Router.connect()` returns a `RemoteSession` (route, open SFTP client, home directory). `RemoteFs` works on one open session and never connects by itself, so a run routes and checks the host key once.
- `RemoteFs`: list projects (subdirectories, most recently modified first, file count, lastModified; refreshes ProjectCache), create project (`ProjectName`), ensure a project directory exists (`ProjectName`, used by the engine; an item whose stored project name fails `ProjectName.parse` counts as a failed attempt), list files (name, size, mtime; `.part` excluded), delete file, delete `.part`.
- `ConnectionProbe`: per address reachable or not with latency and key match, folder writable, project count.

## YouTube mode and tagging logic

- `ModeController`: `start()`, `stop()` and `changeProject()` each first call `enforceAutoOff(now)`. `start()` opens a Session for the current project. `stop()` closes it and runs reconciliation; it is a no-op without an active session. `changeProject(ProjectName)` while on closes the current session and opens one for the new project; while off it only sets the current project.
- Tag rule: an item is tagged when its DATE_ADDED falls inside a session window of the project, it is a video (or a photo when tagPhotos is on), and it is not in Exclusion. An open session window extends to now.
- `Reconciler.reconcile()`: query the MediaSource for items in all session windows and insert missing TaggedItems (QUEUED, with sessionId); idempotent; returns the inserted count.
- Auto-off: deadline = later of session start and last tag, plus the delay; none for never. `enforceAutoOff(now)` closes an active session whose deadline has passed with endedAt = deadline, so clips recorded after it are never tagged.
- Untag (any item) and Untag last (newest item of the active session) share one operation: if the item is DONE, delete the remote final file first, and if that fails change nothing locally; otherwise delete the row and add its mediaStoreId to Exclusion.
- Edge cases: `start()` with no current project does nothing and reports NO_PROJECT; `start()` with a session already active does nothing; `untagLast()` with no active session does nothing; 
- Manual add takes a target project (the Add clips screen's header picker, defaulting to the current project; choosing it never changes the current project or a running session) and tags the selected items to it with sessionId null, removes matching Exclusions, inserts them QUEUED, and calls `UploadScheduler.syncNow()`.

## MediaStore adapter

Android implementations of `MediaSource` and `SourceReader` over MediaStore (video and image collections, DATE_ADDED ranges converted to millis, IS_PENDING, size, duration, input stream at an offset), a gallery query (newest first, type filter), `triggerUris(tagPhotos)` (external video URI, plus images when tagPhotos), thumbnail loading, and a debug-only `dev.clipsync.debug.DUMP_MEDIA` receiver that logs the 10 newest videos to logcat tag `ClipSyncDebug`.

## Verification

- JVM tests for: manifest declarations; palette; Settings defaults and round-trips; entity schema; every DAO method; ProjectName parsing and usage; every StatusCopy rule, title, text, action set, label, pill and color; StatusRepository persistence and emissions, including `resetGiveUp()` clearing both fields; Formatters; key generation, routing order, timeouts, non-default port and username, TOFU and mismatch handling (MINA SSHD); Forget host key; RemotePaths and RemoteFs; the eligibility rules above including HOST_KEY_CHANGED precedence and NO_ROUTE not being cleared by eligibility; every engine step above including the reset on a PAUSED run, IS_PENDING skipping, cancellation, cooperative stop, resume, and logging; Backoff; tag rule, reconciliation, ModeController with enforcement; Untag and manual add.
- Device evidence (Pixel 10, Android 17, `~/Android/Sdk/platform-tools/adb`): the DUMP_MEDIA receiver lists recent videos with DATE_ADDED matching `content query` × 1000.
- Ownership checks (source scans that fail on a bypass): StatusCopy strings, ProjectName APIs, RemotePaths, UploadPolicy reads, Untag, Formatters, and `setGaveUp`/`setNoRouteSince` writes outside StatusRepository.
