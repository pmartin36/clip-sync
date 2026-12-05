package dev.clipsync.commands

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val COMMANDS_PATH = "src/main/java/dev/clipsync/commands/Commands.kt"
private const val COMMANDS_GRAPH_PATH = "src/main/java/dev/clipsync/commands/CommandsGraph.kt"
private const val APP_GRAPH_PATH = "src/main/java/dev/clipsync/app/AppGraph.kt"
private const val MODE_DIR = "src/main/java/dev/clipsync/mode/"

/** One message per use of the ModeController type or the modeController member outside their owners at [relPath]. */
fun modeOwnershipViolations(source: String, relPath: String): List<String> {
    val code = SourceScan.codeOnly(source)
    val out = mutableListOf<String>()
    val typeAllowed = relPath.startsWith(MODE_DIR) || relPath == COMMANDS_PATH || relPath == APP_GRAPH_PATH
    if (!typeAllowed) Regex("""\bModeController\b""").findAll(code).forEach { out.add("$relPath: ModeController identifier") }
    val memberAllowed = relPath == APP_GRAPH_PATH || relPath == COMMANDS_GRAPH_PATH
    if (!memberAllowed) Regex("""\.\s*modeController\b""").findAll(code).forEach { out.add("$relPath: .modeController access") }
    return out
}

class ModeOwnershipTest {
    private fun fails(code: String, path: String) = assertTrue(code, modeOwnershipViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String) = assertEquals(code, emptyList<String>(), modeOwnershipViolations(code, path))

    @Test fun workFileNamingTypeFails() = fails("class X(val c: ModeController)", "src/main/java/dev/clipsync/work/X.kt")
    @Test fun debugFileCallingMemberFails() =
        fails("AppGraphs.get(c).modeController.stop()", "src/debug/java/dev/clipsync/debug/R.kt")
    @Test fun uiFileCallingMemberFails() = fails("graph.modeController.start()", "src/main/java/dev/clipsync/ui/S.kt")
    @Test fun typeInCommandsGraphFails() = fails("val c: ModeController", COMMANDS_GRAPH_PATH)

    @Test fun refresherStartPasses() = passes("NotificationRefresher.start(scope)", "src/main/java/dev/clipsync/ui/S.kt")
    @Test fun commentMentionPasses() = passes("/** ModeController */\n// .modeController", "src/main/java/dev/clipsync/data/db/ItemLock.kt")
    @Test fun commandsMayNameType() = passes("class Commands(private val modeController: ModeController)", COMMANDS_PATH)
    @Test fun appGraphMayNameTypeAndMember() = passes("val m: ModeController = x.modeController", APP_GRAPH_PATH)
    @Test fun modePackageMayNameType() = passes("class ModeController", "${MODE_DIR}ModeController.kt")
    @Test fun commandsGraphMayReadMember() = passes("Commands(g.modeController)", COMMANDS_GRAPH_PATH)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        val paths = files.map { SourceScan.relPath(it) }
        assertTrue(COMMANDS_PATH in paths); assertTrue(COMMANDS_GRAPH_PATH in paths); assertTrue("src/main/java/dev/clipsync/data/db/ItemLock.kt" in paths)
        assertEquals(emptyList<String>(), files.flatMap { modeOwnershipViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
