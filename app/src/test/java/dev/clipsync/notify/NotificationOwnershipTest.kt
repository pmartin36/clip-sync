package dev.clipsync.notify

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val REFRESHER_PATH = "src/main/java/dev/clipsync/notify/NotificationRefresher.kt"
private const val DEFINITION_PATH = "src/main/java/dev/clipsync/notify/StatusNotification.kt"

/** One message per use of notification id 1 outside its owner at [relPath]. */
fun notificationOwnershipViolations(source: String, relPath: String): List<String> {
    if (relPath == REFRESHER_PATH) return emptyList()
    val code = SourceScan.codeOnly(source)
    val call = Regex("""\.(notify|cancel)\s*\(\s*(?:[^,()]*,\s*)?(?:[\w.]*\.)?(?:NOTIFICATION_ID|1)\s*[,)]""")
    val out = call.findAll(code).map { "$relPath: id 1 call ${it.value}" }.toMutableList()
    if (relPath != DEFINITION_PATH) {
        Regex("""\bNOTIFICATION_ID\b""").findAll(code).forEach { out.add("$relPath: NOTIFICATION_ID reference") }
    }
    return out
}

class NotificationOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, notificationOwnershipViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), notificationOwnershipViolations(code, path))

    @Test fun constantNotify() = fails("nm.notify(StatusNotification.NOTIFICATION_ID, n)")
    @Test fun literalNotify() = fails("nm.notify(1, n)")
    @Test fun literalCancel() = fails("nm.cancel(1)")
    @Test fun compatCancel() = fails("NotificationManagerCompat.from(c).cancel(StatusNotification.NOTIFICATION_ID)")
    @Test fun taggedNotify() = fails("nm.notify(\"tag\", 1, n)")
    @Test fun aliasedId() = fails("val id = StatusNotification.NOTIFICATION_ID")

    @Test fun otherIdNotify() = passes("nm.notify(2, n)")
    @Test fun jobCancel() = passes("job.cancel()")
    @Test fun otherCancel() = passes("x.cancel(10)")
    @Test fun commentIgnored() = passes("// nm.notify(1, n)")
    @Test fun refresherExempt() = passes("nm.notify(StatusNotification.NOTIFICATION_ID, n)", REFRESHER_PATH)
    @Test fun definitionExempt() = passes("const val NOTIFICATION_ID = 1", DEFINITION_PATH)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == REFRESHER_PATH })
        assertEquals(emptyList<String>(), files.flatMap { notificationOwnershipViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
