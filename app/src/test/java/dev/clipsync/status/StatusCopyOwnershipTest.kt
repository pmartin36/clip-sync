package dev.clipsync.status

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val STATUS_COPY_PATH = "src/main/java/dev/clipsync/status/StatusCopy.kt"

private val PHRASES = listOf(
    " tagged · ", " left · ", "Waiting for connection", "waiting for connection",
    "clips paused · on mobile data", "clips waiting · tap to sync", "Uploads stopped", "Host key changed",
    "host key changed", "Finishing uploads", "YouTube mode on", "All clips uploaded", "Connected · ",
    "Not connected", "Paused · mobile data", "On editing machine", "Only on editing machine",
    "Failed · tap to retry", "Recording since", "Uploading ", "Choose project",
    "Editing machine not reachable", "last listed",
)
private val WHOLE = setOf("Queued", "Stop", "Untag last", "Change project", "Upload now", "Open settings", "Stop sync")
private val COUNT_TEMPLATE = Regex("""[$][{]?[A-Za-z_.]+[}]? (queued|failed)""")
private val UNICODE_ESCAPE = Regex("""\\u([0-9a-fA-F]{4})""")

/** One message per string literal in [source] at [relPath] that spells a status phrase owned by StatusCopy. */
fun statusCopyViolations(source: String, relPath: String): List<String> {
    if (relPath == STATUS_COPY_PATH) return emptyList()
    return SourceScan.stringLiterals(source).mapNotNull { literal ->
        val text = UNICODE_ESCAPE.replace(literal.text) { it.groupValues[1].toInt(16).toChar().toString() }
        val hit = PHRASES.any { text.contains(it) } || COUNT_TEMPLATE.containsMatchIn(text) || text in WHOLE
        if (hit) "$relPath:${literal.line}: status literal ${literal.text}" else null
    }
}

class StatusCopyOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, statusCopyViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), statusCopyViolations(code, path))

    @Test fun waitingForConnection() = fails("val s = \"Waiting for connection\"")
    @Test fun queuedTemplate() = fails("val s = \"\$m queued\"")
    @Test fun failedBracedTemplate() = fails("val s = \"\${k} failed\"")
    @Test fun uploadNow() = fails("val s = \"Upload now\"")
    @Test fun stop() = fails("val s = \"Stop\"")
    @Test fun taggedSeparator() = fails("val s = \"\$n tagged · x\"")
    @Test fun escapedSeparator() = fails("val s = \"\$n tagged \\u00b7 x\"")
    @Test fun insideTemplate() = fails("val s = \"\${if (x) \"Stop sync\" else \"\"}\"")
    @Test fun chooseProject() = fails("val s = \"Choose project\"")
    @Test fun notReachableInUi() = fails("val s = \"Editing machine not reachable\"", "src/main/java/dev/clipsync/ui/X.kt")
    @Test fun lastListedInUi() = fails("val s = \"x · last listed \$t\"", "src/main/java/dev/clipsync/ui/X.kt")
    @Test fun notReachableInOwner() = passes("val s = \"Editing machine not reachable\"", STATUS_COPY_PATH)
    @Test fun onlyOnEditingMachine() = fails("val s = \"Only on editing machine\"")

    @Test fun uploadFailedTimeout() = passes("val s = \"upload failed: timeout\"")
    @Test fun hostKeyMismatch() = passes("val s = \"host key mismatch\"")
    @Test fun noReachableAddress() = passes("val s = \"no reachable address\"")
    @Test fun commentIgnored() = passes("// \"Upload now\"")
    @Test fun ownerExempt() = passes("val s = \"Upload now\"", STATUS_COPY_PATH)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == STATUS_COPY_PATH })
        assertEquals(emptyList<String>(), files.flatMap { statusCopyViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
