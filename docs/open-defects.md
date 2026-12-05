# Open defects

## Non-string-aware comment strippers in source-scan tests
- SEVERITY: low
- FEATURE: clip-sync-m1-core (found validating b1-t3)
- OWNER: unassigned
- OBSERVATION: app/src/test/java/dev/clipsync/testing/SourceScan.kt:105-120 `stripComments` (used by `timeViolations`, app/src/test/java/dev/clipsync/InterfaceShapeTest.kt:28) and the private regex `stripComments` at app/src/test/java/dev/clipsync/data/ProjectNameUsageTest.kt:13-16 both treat `//` inside a string literal (for example `"content://media"`) as a line comment and drop the rest of that line. A banned time call, or a project-name function parameter, that follows such a literal on the same line is not checked. `stripComments` in SourceScan also ends nested block comments at the first `*/`.
- FIX: back both checks with the string-aware `SourceScan.Lexer` (comment-free text with strings kept) and delete the two separate implementations.
