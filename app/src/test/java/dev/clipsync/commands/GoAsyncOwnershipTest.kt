package dev.clipsync.commands

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RECEIVER_ASYNC_PATH = "src/main/java/dev/clipsync/commands/ReceiverAsync.kt"

/** One message per goAsync( call in code at [relPath] other than inside ReceiverAsync.kt. */
fun goAsyncViolations(source: String, relPath: String): List<String> {
    if (relPath == RECEIVER_ASYNC_PATH) return emptyList()
    return Regex("""\bgoAsync\s*\(""").findAll(SourceScan.codeOnly(source)).map { "$relPath: goAsync call" }.toList()
}

class GoAsyncOwnershipTest {
    @Test fun debugReceiverCallingGoAsyncFails() =
        assertTrue(goAsyncViolations("val r = goAsync()", "src/debug/java/dev/clipsync/debug/R.kt").isNotEmpty())
    @Test fun receiverQualifiedCallInMainFails() =
        assertTrue(goAsyncViolations("receiver.goAsync()", "src/main/java/dev/clipsync/work/X.kt").isNotEmpty())
    @Test fun helperMayCallGoAsync() = assertEquals(emptyList<String>(), goAsyncViolations("receiver.goAsync()", RECEIVER_ASYNC_PATH))
    @Test fun commentMentionPasses() =
        assertEquals(emptyList<String>(), goAsyncViolations("// goAsync()\n/* goAsync() */", "src/main/java/dev/clipsync/ui/S.kt"))

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        val paths = files.map { SourceScan.relPath(it) }
        assertTrue(RECEIVER_ASYNC_PATH in paths)
        assertTrue(paths.any { it.startsWith("src/debug/") })
        assertEquals(emptyList<String>(), files.flatMap { goAsyncViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
