# Clip Sync v1 spec

This is the full product spec. It is built in five milestones, each with its own contract: `docs/specs/m1-core.md`, `docs/specs/m2-background.md`, `docs/specs/m3-screens.md` (widget, picker, settings), `docs/specs/m4-library.md` (main screen, gallery, first run; checked on the emulator), and `docs/specs/m5-device.md` (recording and standby checks on the emulator). After milestone 5, the final check runs by hand on the Pixel 10.

Android app that tags videos recorded while "YouTube mode" is on and uploads them over SFTP into per-project folders on a Linux editing machine. Nothing is installed on the editing machine beyond its existing `sshd`.

Visual reference: `docs/mockups/*.dc.html` (HTML mockups; open in a browser or read the markup). Board mapping:

| Mockup | Surface |
|---|---|
| `Main.dc.html` | Home screen widget content per state (the layout is described under Widget below) |
| `Picker.dc.html` | Project picker bottom sheet |
| `Settings.dc.html` | Settings screen |
| `Notification.dc.html` | Status bar icon and ongoing notification |
| `Home.dc.html` | App main screen |

Copy, layout, states and colors in the mockups are requirements unless this spec says otherwise. Accessibility attributes in the mockups (`aria-label`, `role`, `alt`) are not requirements; the app needs no content descriptions.

## Platform and stack

- Kotlin, Jetpack Compose (Material 3) with the Orbitron font (SIL OFL, `res/font/orbitron.ttf`, license in `assets/licenses/`), Jetpack Glance for the widget, Room, DataStore, WorkManager, SSHJ for SSH/SFTP.
- `minSdk 31`, `compileSdk 36`, `targetSdk 36`. Application id `dev.clipsync`.
- Gradle wrapper checked in. Android SDK at `~/Android/Sdk` (write `local.properties` with `sdk.dir`, gitignored). JDK 21 is installed. No system Gradle: bootstrap the wrapper by downloading a Gradle distribution into a temp dir.
- Dark theme only. Palette from the mockups: background `#121417`, surface `#1C1F23`, text `#ECEEF0`, muted `#A3AAB2`, border `#3A3F46`, accent `#8AB0FF` (text on accent `#0E1420`), record red `#E5484D`, success `#5FD38D`, warning `#F5B971`, danger `#FF8A80`. Font: system default (Roboto) is acceptable in place of Inter.
- App is sideloaded (debug APK), not distributed through Play.

## Background model

The app follows Android's standard auto-upload pattern: event-driven WorkManager work, no long-running service.

- No foreground service and no `Service` subclass in the app. Nothing runs between events.
- New clips are detected by a WorkManager content-URI trigger on the MediaStore video collection (and images when "Tag photos too" is on), active only while the mode is on.
- All uploads run in one unique WorkManager job, `clip-sync-upload`. WorkManager guarantees one run of a unique name at a time; an in-process lock in front of the upload engine guards the moment a run is being replaced.
- Requests to upload come from three places and use these policies against the current state of `clip-sync-upload`:
  - new work arrived (new clip tagged, mode stopped, Forget host key, retry follow-up): nothing scheduled → enqueue; waiting → keep; running → append one follow-up run (`APPEND_OR_REPLACE`), so a clip tagged during a run is never missed.
  - manual Sync (user tap): nothing scheduled → enqueue expedited; waiting → replace with an expedited run that starts now; running → append one follow-up run. Never cancels a running upload.
  - required network changed (Upload now, mobile-data setting): waiting → replace with a run carrying the new network constraint; running → append; nothing scheduled → enqueue.
- Widget and notification buttons go to a non-exported broadcast receiver in the app. They never open an activity unless the button's purpose is to open one (Change project, Open settings, the widget project name, the widget body).
- Auto-off is a delayed unique WorkManager job, `clip-sync-autooff`, replaced whenever the deadline moves.
- WorkManager persists jobs across reboots and reruns interrupted work by itself.
- Settings offers a one-time "Unrestricted battery" setup (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) and shows whether it is on, so the app keeps network access when Android ranks it as rarely used.

## Gate

Every task must leave this passing from the repo root:

```
./gradlew testDebugUnitTest assembleDebug
```

Business logic lives in plain Kotlin classes with JVM unit tests. SFTP behavior is tested against an in-process Apache MINA SSHD server (test dependency) with a temp directory as its filesystem root. WorkManager behavior is tested with `work-testing` (TestDriver / synchronous executor). Android framework code (MediaStore, receivers, widget, Compose UI) stays thin over the tested logic.

## Data model

- **Settings** (DataStore): username, projects folder (default `~/Videos/YouTube`), port (default 22), ordered address list (default empty; each entry has a label and host), allow mobile data (default false), tag photos (default false), auto-off delay (30 min, 1 h, 2 h default, 4 h, never), current project name, trusted host key fingerprint (nullable).
- **Session** (Room): id, project, startedAt, endedAt (nullable while active).
- **TaggedItem** (Room): mediaStoreId (unique), contentUri, displayName, sizeBytes, dateAddedMillis, mimeType, durationMs (nullable), project, sessionId (nullable for manual adds), state (QUEUED, UPLOADING, DONE, FAILED), bytesUploaded, attempts, lastError (nullable), uploadedAt (nullable), routeUsed (nullable), sourcePending (true when tagged while the MediaStore item was still pending; default false), phoneDeleted (true once the phone's copy of an uploaded item was deleted; default false). Database version 3, auto-migrated from 1 and 2.
- **Exclusion** (Room): mediaStoreId. Untagged items go here so reconciliation does not re-add them.
- **ProjectCache** (Room): name, fileCount, lastModified, refreshedAt, pendingCreate. Used when offline.
- **Upload-now flag** (Settings DataStore, key `uploadNowActive`, boolean, default false): set by "Upload now", read by the upload policy, cleared by the upload engine when nothing is pending.
- **Status** (DataStore, separate file): blocked reason (NONE, NO_ROUTE, PAUSED_MOBILE_DATA, HOST_KEY_CHANGED), retry streak, `noRouteSince` (nullable time), `gaveUp` (boolean).

### Persistence API

All DAO methods live in the database task's `Daos.kt` so no later task edits it. Required methods:

- SessionDao: `insert(session): Long`, `close(id, endedAt)`, `active(): Session?`, `activeFlow(): Flow<Session?>`, `byProject(project): List<Session>`, `all(): List<Session>`.
- TaggedItemDao: `insertIgnore(item): Long` (ignore on mediaStoreId conflict), `byId`, `byMediaStoreId(id): TaggedItem?`, `byMediaStoreIds(ids): List<TaggedItem>`, `byProject(project): Flow<List<TaggedItem>>`, `nextQueued(): TaggedItem?` (oldest QUEUED by dateAddedMillis), `newest()`, `newestQueued()`, `countInSession(sessionId): Flow<Int>`, `lastTagMillisInSession(sessionId): Long?`, `updateState(id, state)`, `updateProgress(id, bytesUploaded)`, `markFailedAttempt(id, attempts, lastError)`, `markDone(id, uploadedAt, routeUsed)`, `markSourceFinished(id, displayName, durationMs)` (also clears sourcePending), `markPhoneDeleted(ids)` (DONE items only), `resetAttempts(id)` (attempts 0, state QUEUED, lastError null), `delete(id)`, `countByState(): Flow<Map<State, Int>>`, `countDoneInProject(project): Flow<Int>`, `hasPending(): Boolean` (any QUEUED, UPLOADING, or FAILED with attempts < 5).
- ExclusionDao: `insert(mediaStoreId)`, `delete(mediaStoreId)`, `contains(mediaStoreId): Boolean`, `all(): List<Long>`.
- ProjectCacheDao: `replaceAll(list)`, `upsert(entry)`, `all(): Flow<List<ProjectCacheEntry>>`.

## Status copy

All user-visible status strings come from one `StatusCopy` object (plain Kotlin, unit tested per state). No other file builds these strings. Inputs: mode on/off, blocked reason, queue counts, current upload percent and route, project, session start time, upload job state (none, waiting, running), gaveUp.

Status line (notification text, except where the notification rule below says otherwise):

| Mode | State | Text |
|---|---|---|
| off | nothing pending | `All clips uploaded` |
| on | nothing pending | `<n> tagged · all uploaded` |
| on | uploading | `<n> tagged · uploading <pct>% · <route>` |
| off | uploading | `<n> left · <pct>% · <route>` |
| on | NO_ROUTE | `<n> tagged · waiting for connection` |
| off | NO_ROUTE, not given up | `<n> left · waiting for connection` |
| any | PAUSED_MOBILE_DATA | `<n> clips paused · on mobile data` |
| any | HOST_KEY_CHANGED | `Uploads stopped · host key changed` |
| off | pending, given up or no upload job scheduled | `<n> clips waiting · tap to sync` |

Status column (widget and main screen mode card): a main line, then either a sub line or a progress bar. `StatusCopy.statusColumn(view)` builds it; the first matching row wins. `<n>` is the session's tagged count, `<m>` the pending count, `<k>` the failed count. A red dot precedes the main line while the mode is on.

| Mode | State | Main | Below |
|---|---|---|---|
| any | HOST_KEY_CHANGED | `Stopped` (danger) | `Host key changed` |
| any | PAUSED_MOBILE_DATA | `<m> paused` (warning) | `Tap to upload` |
| on | uploading | `<n> tagged` | progress bar |
| off | uploading | `<m> queued` | progress bar |
| on | NO_ROUTE | `<n> tagged` | `No connection` (warning) |
| off | pending, given up or no upload job scheduled | `<m> waiting` (warning) | `Tap to sync` |
| off | NO_ROUTE | `<m> queued` | `No connection` (warning) |
| on | pending | `<n> tagged` | `<m> queued` |
| off | pending | `<m> queued` | `Waiting to upload` |
| on | failed | `<n> tagged` | `<k> failed` (danger) |
| off | failed | `<k> failed` (danger) | `Open to retry` |
| on | nothing pending | `<n> tagged` | check mark, `All uploaded` |
| off | nothing pending | `<c> clips` (the current project's uploaded clip count) | check mark, `All uploaded` |

Sub lines are muted unless marked. Tapping the status column: PAUSED_MOBILE_DATA runs Upload now, HOST_KEY_CHANGED opens Settings, the `Tap to sync` state runs Sync (on the main screen also whenever items are pending and no upload is running); otherwise the widget opens the main screen and the main screen does nothing.

Notification: shown while the mode is on, and while an upload run is active with the mode off; removed otherwise. Title: mode on `YouTube mode on · <project>`; HOST_KEY_CHANGED with mode on `Uploads stopped · <project>` (text `Host key changed. Open settings to review.`); mode off with an upload running `Finishing uploads · <project>`. Notification text is the status line, except mode on while uploading, which names the file as in the mockup: `<n> tagged · uploading <displayName> · <pct>% · <route>`. Actions (max 3): mode on normal: Stop, Change project; mode on PAUSED_MOBILE_DATA: Stop, Upload now; mode on HOST_KEY_CHANGED: Open settings, Stop; mode off upload running: Stop sync.

Connection pill (blocked reason wins, precedence HOST_KEY_CHANGED > PAUSED_MOBILE_DATA > NO_ROUTE): `Host key changed`, `Paused · mobile data`, `Waiting for connection`; otherwise `Connected · <route>` (last connection succeeded), `Not connected` (last attempt failed), `Not connected yet` (no attempt since process start).

Row labels: `Queued`, `Uploading <pct>% · <route>`, `On editing machine`, `Failed · tap to retry`, `Only on editing machine`.

Color per state: warning `#F5B971` for NO_ROUTE, PAUSED_MOBILE_DATA and clips waiting, danger `#FF8A80` for HOST_KEY_CHANGED and Failed, success `#5FD38D` for On editing machine, accent `#8AB0FF` for Uploading, muted `#A3AAB2` otherwise. `StatusCopy` returns the color token with the text.

## Project names

`ProjectName` is a value class whose only constructor path is `ProjectName.parse(raw): ProjectName?`, which rejects empty or blank names, names containing `/`, and `.` or `..`, and trims whitespace. Every API that creates or selects a project (picker create, offline create, settings current project, remote mkdir) takes `ProjectName`, never `String`.

## SSH identity and host keys

- At app start (`Application.onCreate`), generate an ed25519 key pair if none exists.
- Connections authenticate as the Settings username on the Settings port with that key. Store the private key in app-private storage. Expose the public key in OpenSSH one-line format with comment `clip-sync`.
- Settings shows the public key with Copy (clipboard) and Share (share sheet) buttons.
- Host key policy: trust on first use. The first successful connection stores the server's host key SHA256 fingerprint. Later connections on any address must present the same key. A mismatching key makes that address count as unreachable for routing. If every address that answered presented a mismatching key, the app enters the HOST_KEY_CHANGED state: uploads halt, the widget shows "Stopped" over "Host key changed", the notification shows "Uploads stopped · host key changed", and Settings offers "Forget host key", which clears the trusted key so the next connection re-trusts. Forget host key also sets the blocked reason to NONE and, when items are pending, requests an upload, so the widget leaves the HOST_KEY_CHANGED state.

## Routing

- To connect, try the addresses in their configured order. Connect timeout 2 s per address. Use the first address that answers and presents the trusted key (or any key when none is trusted yet).
- Report the route used by its label ("Primary" or "Backup") in the UI.
- With no reachable address (NO_ROUTE), items stay QUEUED and the UI shows "waiting for connection". The upload job retries with exponential backoff (start 30 s, cap 5 min). With the mode on it keeps retrying. With the mode off it gives up once 10 minutes have passed with no successful connection, measured from the later of the first NO_ROUTE and the mode stopping; it then sets `gaveUp` and schedules nothing, and the UI shows `<n> clips waiting · tap to sync`. The give-up is applied by the first upload run after the 10 minutes, so it lands within one backoff interval (at most 5 minutes) of the mark when Android runs the job on time: with Unrestricted battery on, or the app in the active standby bucket. Without either, Android may defer that run (55 minutes was measured on the Pixel 10), and the UI keeps showing `<n> left · waiting for connection` until it runs. The app does not use exact alarms to force it. A successful connection, manual Sync and starting the mode clear `gaveUp` and `noRouteSince`.
- Standby measured on the emulator (Android 16, simulated battery, one 50 MB clip per case, 60 minute cap): with Unrestricted battery on, a newly saved clip started uploading 4.6 to 5.3 s after it was saved in the active, working_set, frequent and rare buckets and under forced Doze. With it off, the upload started 4.8 s after saving in active and 4.7 s in frequent; in working_set and rare it had not started 60 minutes after saving, because Android did not run the app's content-trigger job (working_set: the ready job was held by job batching; rare: the job was out of standby quota). Each case was measured once. The app does not work around this deferral; the Settings helper for "Unrestricted battery" states it.
- With no network at all, or a metered network without permission, the upload job waits on its WorkManager network constraint (no retries, no give-up). Eligibility is evaluated on every upload request and at the start of every run, so the state is visible even while the job waits. Eligibility sets or clears only PAUSED_MOBILE_DATA, sets NO_ROUTE when there is no network at all, never clears NO_ROUTE (only a successful connection does), and never replaces HOST_KEY_CHANGED (only Forget host key does). Only NO_ROUTE counts toward the give-up; upload failures after a successful connection retry with backoff based on the item's attempt count (30 s, 60 s, 120 s, ...) up to the 5-attempt limit. Network policy: upload only on unmetered networks unless "Allow uploads over mobile data" is on, or the user triggered the one-time "Upload now" (widget status area or notification), which allows metered networks until the current queue empties. On metered networks without permission, the state is PAUSED_MOBILE_DATA.

## Upload engine

- Destination: `<projects folder>/<project>/<displayName>`. `~` expands to the SFTP session's home directory. Create the project directory (mkdirs) if missing.
- Write to `<displayName>.part`. When starting, if `.part` exists, resume by appending from its current size. If the final file already exists with the same size, mark DONE without uploading.
- When the `.part` size equals the source size, rename it to the final name, then mark DONE with uploadedAt and routeUsed.
- At the start of every run, reset any UPLOADING rows to QUEUED (a previous run was interrupted). Set an item UPLOADING when its transfer starts.
- Process the queue oldest first, one file at a time, until nothing is QUEUED. Report progress (bytes and percent) to the UI, widget and notification. Throttle widget updates: update on state changes and at 10-point progress steps, not every percent.
- Stop cooperatively when WorkManager stops the run (checked between chunks); the item stays UPLOADING and the next run resumes it from the `.part`.
- A failure increments attempts and stores lastError. Retry automatically with backoff. After 5 failed attempts mark FAILED; the main screen row menu offers Retry, which resets attempts.
- Wait until a MediaStore item has `IS_PENDING = 0` before uploading it. A row tagged while its MediaStore item was still pending (`sourcePending`) takes the item's final display name and duration when it finishes, before the upload, so the file on the editing machine has the camera's final name. If the MediaStore item is deleted before it ever finished (the camera abandoned it), the row is removed instead of failed.
- Cancellation: the engine re-reads the item's row between chunks (at least every 4 MB) and immediately before the rename. If the row is gone (untagged), it stops, deletes the remote `.part`, and does not rename. Untagging an item that is already DONE deletes the remote final file instead.
- Log `UPLOAD_START <id> <bytes> offset=<resumeOffset>` and `UPLOAD_DONE <id> <bytes> <ms>` to logcat tag `ClipSyncUpload` for device measurements.

## YouTube mode and tagging

- Starting the mode opens a Session for the current project, enables the content-URI trigger, schedules auto-off and posts the notification. Stopping it closes the session, disables the trigger, cancels auto-off and requests an upload of anything pending.
- A MediaStore item is tagged when its `DATE_ADDED` falls inside a session window of the project, it is a video (or a photo when "Tag photos too" is on), and it is not in Exclusion.
- Each content-URI trigger run reconciles and requests an upload if it tagged anything or anything tagged is still waiting to upload (a clip whose recording outlasted the engine's IS_PENDING wait is uploaded when its row is finished).
- Reconciliation: on app start, each trigger run, each upload run and mode stop, query MediaStore for items in all session windows and insert any missing TaggedItems.
- Untag (any item, from the main screen row menu): delete the TaggedItem row, add its mediaStoreId to Exclusion, and, if it was DONE, delete the remote file. If that remote delete fails, nothing changes locally. An in-flight upload stops through the engine's cancellation check above.
- Auto-off: stop the mode automatically when no new item has been tagged for the configured delay, measured from the later of session start and the last tag. "Never" disables it. Every mode start, stop and project change first enforces any passed deadline, closing the session with endedAt set to the deadline, so clips recorded after it are never tagged.
- Changing project while the mode is on closes the current session and opens a new one for the new project.

## Notification

- One notification (id 1), posted and removed by a single refresher that follows the status, as described in Status copy. It is a regular ongoing notification; on Android 14+ the user can swipe it away, which stops nothing.
- Layout as in `Notification.dc.html`, except the small icon: monochrome sync-play icon `ic_stat_clip` (two sync arrows around a play button), title, text, progress bar while uploading, action buttons, body tap opens the main screen.
- Request `POST_NOTIFICATIONS` at first launch.

## App icon

- Adaptive launcher icon: a blue-to-violet gradient (`#2F7BFF` top left to `#7B4DFF` bottom right) with a soft white highlight on the top half, and a white sync-play glyph (two sync arrows around a play button with a clear gap between them) filling about 85% of the visible circle. A monochrome layer with the same glyph provides the themed icon.

## Widget (Glance, 3×1)

Default size 3×1 (`minWidth` 180dp), dark surface with 28dp corners. A small `CLIP SYNC` wordmark in Orbitron (letter-spaced, label gray) sits at the top center, drawn as a vector so the launcher needs no font. Below it, one row:

- Play/stop: a 60dp circle with a gradient, play `#2F7BFF` to `#7B4DFF`, stop `#FF5A5F` to `#D6336C`, with a white icon.
- Project column (half the remaining width): a letter-spaced `PROJECT` label over the project name with a chevron. A long name ellipsizes and keeps the chevron.
- A thin vertical divider.
- Status column (the other half): the status column from Status copy.

- Play opens an invisible `StartModeActivity` that starts the mode and then opens the camera in video mode (`MediaStore.INTENT_ACTION_VIDEO_CAMERA`), or opens the picker when there is no current project. Stop stops the mode through the app's broadcast receiver. Tapping the project name opens the picker. Tapping the status column does what Status copy says. Tapping anywhere else on the widget, outside its buttons, opens the main screen.
- Long-press reconfigure (`widgetFeatures="reconfigurable|configuration_optional"` with a configure activity) opens Settings; placing the widget skips the configure screen. The configure activity is declared `exported="true"` with an `android.appwidget.action.APPWIDGET_CONFIGURE` intent filter.

## Project picker

Bottom sheet over the home screen, as in `Picker.dc.html`. Implemented as a separate activity with a translucent theme, `excludeFromRecents`, and its own task affinity, so it never brings up the main screen.

- Header "Project", subtitle "Folders in <projects folder>", gear button opening Settings.
- "New project" text field and Create button. Helper text "Creates <projects folder>/<name> and switches to it." Create runs mkdir over SFTP and sets the current project. Offline, the project is saved locally and its folder is created by the first upload. Names: reject empty, `/`, `.` and `..`.
- List of existing projects (subdirectories of the projects folder), most recently modified first, each with "<n> clips · <date>". The current project has a check mark. Tapping one sets it as current and closes the sheet.
- Offline: show the cached list, plus the footer note from the mockup.

## Main screen

As in `Home.dc.html`:

The main screen uses the widget's styling.

- App bar: `CLIP SYNC` in Orbitron SemiBold (16sp, letter-spaced), then, right-aligned beside the settings gear, the connection status as a dot and text in its token color (no pill background).
- Mode card: the widget's row at a larger size (64dp gradient play/stop, `PROJECT` label over the project name and chevron, divider, status column). Play that starts the mode also opens the camera in video mode; the project name opens the picker.
- "In this project" header with path, file count, total size and how much of it is still on the phone (`(<size> on phone)`, or `(none on phone)`), and a "Free up space" button while at least one clip can be deleted from the phone.
- One merged list of the current project, grouped by day, newest first:
  - Local TaggedItems for this project, with phone thumbnail (`ContentResolver.loadThumbnail`), duration overlay, size, time and state: "Queued", "Uploading <pct>% · <route>" with progress bar, "On editing machine", "Failed · tap to retry".
  - Remote files from an SFTP listing of the project folder. A remote file matching a local item by name and size merges into that row. Remote-only files show a file icon and "Only on editing machine". Ignore `.part` files in the listing.
  - The remote listing refreshes on screen open, on pull-to-refresh, and after each upload completes. Offline, show local items only, with the listing marked as last refreshed at a time.
- Row overflow menu: Untag (local items), Retry (failed), Delete from phone (clips that can be deleted from the phone), Delete from editing machine (any remote file, behind a confirmation dialog naming the file; for a clip no longer on the phone the dialog says it deletes the last copy, and confirming removes the file and the clip through Untag).
- Deleting from the phone: a clip's phone copy can be deleted only when it is DONE, still on the phone, and a fresh SFTP listing (taken when the user acts, not the cached one) has a file of the same name and exactly the same size. If the editing machine can't be reached nothing is deleted and a dialog says so. Delete from phone deletes one clip; Free up space deletes every such clip in the project after one confirmation, `Delete <n> clips (<size>) from this phone? They stay on the editing machine.` (`It stays` for one clip). The delete goes through `MediaStore.createDeleteRequest`, so Android asks the user unless the app has media management access; clips already missing from MediaStore count as deleted. Items are marked phoneDeleted when Android reports success, and also whenever the main screen refreshes (on resume and pull to refresh) and finds an uploaded clip of the current project missing from MediaStore, however it was deleted. That check skips clips of a media type the app lacks full read access to. A phoneDeleted clip stays in the list as "Only on editing machine" with a file icon, still counts toward the project's clip count, and its only action is Delete from editing machine.
- An "Add clips" button with the play gradient, bottom right, opens the gallery.

## Gallery (Add clips)

- Grid of MediaStore items, newest first, grouped by day with a "Select all" control per day.
- Filter checkboxes: Videos (default on), Photos (default off).
- "Hide synced" toggle hides items tagged to any project.
- Header project picker: shows the target project, defaulting to the current project. Tapping it opens the same project list as the picker sheet (existing projects most recent first, plus "New project"). Choosing a project here only sets the target for this screen; it does not change the current project or affect a running session.
- Badges compare against the target project: "in this project" (check) when tagged to the target, "in <other project>" otherwise.
- Bottom button "Add <n> to <target project>" tags the selection to the target project (sessionId null), removing any matching Exclusion, queues them and runs a manual Sync.

## Settings

As in `Settings.dc.html`, dark palette, with a Back button in the app bar:

- Editing machine: Username, Projects folder (helper "Each subfolder is a project.").
- Addresses: two fields, "IP / hostname" (required) and "Backup IP / hostname" (optional, helper "Tried when the first doesn't answer, e.g. a Tailscale name."). They are stored as the ordered address list with labels "Primary" and "Backup", which is how the route appears in status text ("Connected · Backup"). Nothing is specific to any VPN. SSH port. Test connection button.
- Test connection result card: per address reachable or not with latency in ms, key match status, "Projects folder writable" with project count.
- Keys: this phone's public key (Copy, Share), trusted host key fingerprint, "Forget host key".
- Uploads: "Allow uploads over mobile data" checkbox (changing it reschedules a waiting upload with the new network rule). Battery row: "Unrestricted battery" with state "On" or a "Turn on" button that opens the system dialog; helper "Keeps uploads prompt. Without it, Android may wait over an hour."
- Phone storage: "Delete without asking" with state "On" or a "Turn on" button that opens the system media management screen (`ACTION_REQUEST_MANAGE_MEDIA`); helper "Free up space deletes uploaded clips from the phone without Android asking each time."
- YouTube mode: "Tag photos too" checkbox, "Turn off automatically" select.

## Permissions and first run

- Manifest (the app's own declarations; WorkManager's library manifest adds its own entries): INTERNET, ACCESS_NETWORK_STATE, READ_MEDIA_VIDEO, READ_MEDIA_IMAGES, READ_MEDIA_VISUAL_USER_SELECTED, READ_EXTERNAL_STORAGE (maxSdkVersion 32), POST_NOTIFICATIONS, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, MANAGE_MEDIA. No FOREGROUND_SERVICE permissions and no service components of the app's own.
- First launch with no addresses configured opens Settings.
- The first-run media request is READ_EXTERNAL_STORAGE on Android 12 and 12L (API 31 and 32) and READ_MEDIA_VIDEO plus READ_MEDIA_IMAGES on API 33 and later. On API 31 and 32, READ_EXTERNAL_STORAGE granted counts as full media access.
- If media access is partial (Android 14+ "selected photos"), show a banner explaining that full access is needed for automatic tagging, with an "Allow all" button. It re-requests when either media permission shows a permission rationale, and otherwise opens the app's system settings (app info).

## Verification

- Unit tests (JVM) cover: StatusCopy for every row of the status tables; ProjectName parsing; routing order, timeout and host key policy (MINA SSHD, including a non-default port and a configured username); resume, rename, existing-same-size skip, cancellation mid-upload and before rename, stale UPLOADING reset, cooperative stop; upload policy (metered, mobile data allowed, upload-now flag set and cleared); the three request policies against none / waiting / running job states (work-testing); retry backoff and the mode-off 10-minute give-up; tagging window and exclusion rules; reconciliation; auto-off timing and enforcement before start, stop and project change; Forget host key clearing the blocked state.
- Device evidence: from milestone 4 on, device checks run on the emulator AVD `clip-sync-test` (Android 16), including the camera recording and the standby test (milestone 5); milestones 1 to 3 also used a Pixel 10 (Android 17) connected over USB (`~/Android/Sdk/platform-tools/adb`). UI tasks install the debug APK and capture `adb exec-out screencap -p` screenshots for each surface and each widget state reachable by test hooks, saved under `.agent_handoffs/`, and compare them against the matching mockup for copy, layout and the state colors above. Evidence includes: notification screenshots for the mockup's states; Settings Share opening the share sheet; first launch requesting POST_NOTIFICATIONS; a Failed row tap resetting the item to Queued; a clip recorded with the mode on uploading without opening the app; killing the process mid-upload and the upload resuming by itself; a manual Sync during a running upload not restarting it.
- Standby test: measured on the emulator on simulated battery (`adb shell dumpsys battery unplug`) with the app forced into each standby bucket (`adb shell am set-standby-bucket dev.clipsync <bucket>`) for active, working_set, frequent and rare, each with Unrestricted battery off and on, and once under forced Doze (`adb shell dumpsys deviceidle force-idle`). For each case record whether and when a 50 MB clip uploads after it is saved (from `ClipSyncUpload` log timestamps). The device is restored afterwards.
- A debug-only broadcast receiver (`dev.clipsync.debug.SET_STATE`, debug build only) may force widget and notification states and load test settings.

## Out of scope for v1

Deleting or trashing clips on the phone, multiple editing machines, browsing other projects' contents from the main screen, playing videos.
