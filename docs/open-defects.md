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
