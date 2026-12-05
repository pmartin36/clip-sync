package dev.clipsync.commands

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val OPERATION_OWNERS = setOf("src/main/java/dev/clipsync/commands/Commands.kt", "src/main/java/dev/clipsync/work/MediaTriggerWorker.kt", "src/main/java/dev/clipsync/work/ModeScheduler.kt")
private val NAME_OWNERS = setOf(
    "src/main/java/dev/clipsync/work/ModeScheduler.kt", "src/main/java/dev/clipsync/work/MediaTriggerWorker.kt", "src/main/java/dev/clipsync/work/AutoOffWorker.kt", "src/main/java/dev/clipsync/work/WorkNames.kt",
)

/** One message per ModeScheduler operation call or mode work-name reference outside its owners at [relPath]. */
fun modeSchedulerOwnershipViolations(source: String, relPath: String): List<String> {
    val code = SourceScan.codeOnly(source)
    val out = mutableListOf<String>()
    if (relPath !in OPERATION_OWNERS) {
        Regex("""\b(onModeStarted|onModeStopped|onDeadlineChanged|onTriggerUrisChanged|ensureModeJobs)\s*\(""")
            .findAll(code).forEach { out.add("$relPath: scheduler operation ${it.value}") }
    }
    if (relPath !in NAME_OWNERS) {
        Regex("""\bWorkNames\s*\.\s*(MEDIA|AUTO_OFF)\b""").findAll(code).forEach { out.add("$relPath: ${it.value}") }
    }
    return out
}

class ModeSchedulerOwnershipTest {
    private fun fails(code: String, path: String) = assertTrue(code, modeSchedulerOwnershipViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String) = assertEquals(code, emptyList<String>(), modeSchedulerOwnershipViolations(code, path))

    @Test fun debugReceiverCallingStartFails() =
        fails("ModeGraph.scheduler(c).onModeStarted(true, null)", "src/debug/java/dev/clipsync/debug/R.kt")
    @Test fun onModeStartedInUiFails() = fails("s.onModeStarted(true, null)", "src/main/java/dev/clipsync/ui/F.kt")
    @Test fun onModeStoppedInUiFails() = fails("s.onModeStopped()", "src/main/java/dev/clipsync/ui/F.kt")
    @Test fun onDeadlineChangedInUiFails() = fails("s.onDeadlineChanged(null)", "src/main/java/dev/clipsync/ui/F.kt")
    @Test fun onTriggerUrisChangedInUiFails() = fails("s.onTriggerUrisChanged(true)", "src/main/java/dev/clipsync/ui/F.kt")
    @Test fun ensureModeJobsInUiFails() = fails("s.ensureModeJobs(true, true, null)", "src/main/java/dev/clipsync/ui/F.kt")
    @Test fun mediaNameInUploadSchedulerFails() = fails("WorkNames.MEDIA", "src/main/java/dev/clipsync/work/AndroidUploadScheduler.kt")
    @Test fun autoOffNameInUploadSchedulerFails() = fails("WorkNames.AUTO_OFF", "src/main/java/dev/clipsync/work/AndroidUploadScheduler.kt")

    @Test fun commentMentionPasses() = passes("// s.onModeStarted(true, null) WorkNames.MEDIA", "src/main/java/dev/clipsync/ui/F.kt")
    @Test fun autoOffWorkerMayNameAutoOff() = passes("WorkNames.AUTO_OFF", "src/main/java/dev/clipsync/work/AutoOffWorker.kt")
    @Test fun workNamesMayNameBoth() = passes("WorkNames.MEDIA; WorkNames.AUTO_OFF", "src/main/java/dev/clipsync/work/WorkNames.kt")
    @Test fun commandsMayCallOperations() = passes("modeScheduler.onModeStarted(true, null)", "src/main/java/dev/clipsync/commands/Commands.kt")
    @Test fun triggerWorkerMayCallDeadline() = passes("onDeadlineChanged(d)", "src/main/java/dev/clipsync/work/MediaTriggerWorker.kt")

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == "src/main/java/dev/clipsync/commands/Commands.kt" })
        assertEquals(emptyList<String>(), files.flatMap { modeSchedulerOwnershipViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
