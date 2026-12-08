# Open defects

## Non-string-aware comment strippers in source-scan tests
- SEVERITY: low
- FEATURE: clip-sync-m1-core (found validating b1-t3)
- OWNER: unassigned
- OBSERVATION: app/src/test/java/dev/clipsync/testing/SourceScan.kt:105-120 `stripComments` (used by `timeViolations`, app/src/test/java/dev/clipsync/InterfaceShapeTest.kt:28) and the private regex `stripComments` at app/src/test/java/dev/clipsync/data/ProjectNameUsageTest.kt:13-16 both treat `//` inside a string literal (for example `"content://media"`) as a line comment and drop the rest of that line. A banned time call, or a project-name function parameter, that follows such a literal on the same line is not checked. `stripComments` in SourceScan also ends nested block comments at the first `*/`.
- FIX: back both checks with the string-aware `SourceScan.Lexer` (comment-free text with strings kept) and delete the two separate implementations.

## Orphan .part when untag cannot reach the server

Untag deletes the remote `.part` of a non-DONE item best-effort after the local removal. If the server is unreachable the row and Exclusion are still written and the `.part` stays on the server. Nothing retries it. Severity: low. OWNER: unassigned.

## Remote leftovers untag does not target after a process kill
- SEVERITY: low
- FEATURE: clip-sync-m1-core (found by research on b3-t2, iteration 2)
- OWNER: unassigned
- OBSERVATION: (b) a process kill during an item's first chunk leaves `<name>.part` on the server while bytesUploaded stays 0 (UploadEngine.kt writes the resume offset before the first progress update), so Untag (app/src/main/java/dev/clipsync/tagging/Untag.kt:40, condition `state == UPLOADING || bytesUploaded > 0`) skips it once the row is reset to QUEUED. (c) a kill between the rename and `markDone` in UploadEngine.transfer leaves the final file under a non-DONE row; Untag of that row deletes only the `.part`, not the final file.
- FIX: a persisted cleanup record of remote leftovers keyed by project + displayName, processed on the next connected run.

## Widget icon buttons have no TalkBack labels
- SEVERITY: low
- FEATURE: clip-sync-m3-screens (found by research on b1-t3, confirmed validating b1-t3)
- OWNER: unassigned
- OBSERVATION: app/src/main/java/dev/clipsync/widget/WidgetContent.kt passes `contentDescription = null` to every Image (play/stop, project chevron, untag, upload now, sync, host-key warning). docs/specs/m3-screens.md "Gate" assigns widget labels to `StatusCopy`, and app/src/main/java/dev/clipsync/status/StatusCopy.kt has no labels for these buttons (`actionLabel(NotificationAction)` has no play or Sync entry). No task in the feature adds them.
- FIX: add widget button labels to `StatusCopy` and pass them as `contentDescription` in WidgetContent.kt.

## Settings from the widget or notification opens over an existing main task
- SEVERITY: low
- FEATURE: clip-sync-m3-screens (found by research on b2-t2, iteration 2; confirmed in the b2-t2 validator device run)
- OWNER: unassigned
- OBSERVATION: the widget host-key button (app/src/main/java/dev/clipsync/widget/WidgetTaps.kt:52), notification OPEN_SETTINGS (app/src/main/java/dev/clipsync/notify/StatusNotification.kt:51) and widget reconfigure (app/src/main/java/dev/clipsync/widget/WidgetConfigureActivity.kt:15) start `ScreenIntents.settings` with `FLAG_ACTIVITY_NEW_TASK` (app/src/main/java/dev/clipsync/ui/ScreenIntents.kt:12-13). SettingsActivity shares the package affinity with MainActivity (AndroidManifest.xml:27-29), so with a MainActivity task present Settings lands on top of it and Back from Settings shows the main screen instead of the home screen. Measured for the identical intent from the picker gear before b2-t2 changed that call site; not separately run for these three entry points.
- FIX: give these entry points a placement that does not join the `dev.clipsync` task (own affinity for SettingsActivity, which needs a manifest change, or a dedicated intent in ScreenIntents).

## sshj client socket runs with Nagle enabled
- SEVERITY: low
- FEATURE: clip-sync-m5-device (found by research on b1-t2, registered validating b1-t2)
- OWNER: unassigned
- OBSERVATION: no `setTcpNoDelay` in sshj-0.41.2.jar or app/src/main (client built at app/src/main/java/dev/clipsync/ssh/Router.kt:33). Host loopback probe: blocking 32 KB SFTP writes moved 32 MB in 28,104 ms (about 28 ms per write); pipelined uploads still pay about 40 ms per chunk flush (32 MB: 1,391 ms at 1 MB chunks vs 462 ms at 4 MB chunks).
- FIX: set TCP_NODELAY on the SSHClient socket (for example via a socket factory).

## Mode stop during a pending recording strands the clip at QUEUED
- SEVERITY: low
- FEATURE: clip-sync-m5-device (found by research on b3-t1, registered validating b3-t1)
- OWNER: unassigned
- OBSERVATION: stopping the mode while a recording is still IS_PENDING requests an upload (app/src/main/java/dev/clipsync/commands/Commands.kt:101-103); the engine waits 120 s for IS_PENDING to clear (app/src/main/java/dev/clipsync/upload/UploadEngine.kt:143-144) and then returns DONE_ALL; the content trigger that would notice the row finishing is cancelled with the mode (app/src/main/java/dev/clipsync/work/ModeScheduler.kt:32-35). The clip stays QUEUED with no upload job until app start or a manual Sync. From code; not measured on device. b3-t1's trigger fix covers only the mode-on case.
- FIX: keep a finish-watch for pending tagged rows after mode stop (for example leave the content trigger armed while `hasPending()` is true), or have the engine schedule a follow-up for rows still pending when the wait expires.
