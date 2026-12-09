package dev.clipsync.commands

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val SCREEN_PATH = Regex("""^src/[^/]+/java/dev/clipsync/(widget|picker|settings|ui|gallery)/""")
private val BANNED = Regex("""\bresetAttempts\b|\b\w*[uU]ploadScheduler\b|\bUntag\b|(?<!::)\buntag\b(?!\s*\()""")

/** One message per Untag, UploadScheduler or resetAttempts reach in a screen-package file. */
fun screenCommandsViolations(source: String, relPath: String): List<String> {
    if (!SCREEN_PATH.containsMatchIn(relPath)) return emptyList()
    return SourceScan.codeOnly(source).lines().flatMapIndexed { i, line ->
        BANNED.findAll(line).map { "$relPath:${i + 1}: ${it.value}" }.toList()
    }
}

class ScreenCommandsOwnershipTest {
    private fun path(pkg: String) = "src/main/java/dev/clipsync/$pkg/X.kt"
    private fun fails(code: String, pkg: String) = assertTrue(code, screenCommandsViolations(code, path(pkg)).isNotEmpty())
    private fun passes(code: String, pkg: String) = assertEquals(code, emptyList<String>(), screenCommandsViolations(code, path(pkg)))

    @Test fun untagBypassFailsInEveryScreenPackage() =
        listOf("widget", "picker", "settings", "ui", "gallery").forEach { fails("untag.untag(id)", it) }
    @Test fun resetAttemptsFailsInEveryScreenPackage() =
        listOf("widget", "picker", "settings", "ui", "gallery").forEach { fails("taggedItemDao.resetAttempts(id)", it) }
    @Test fun schedulerSyncFailsInEveryScreenPackage() =
        listOf("widget", "picker", "settings", "ui", "gallery").forEach { fails("uploadScheduler.syncNow()", it) }
    @Test fun untagImportFails() = fails("import dev.clipsync.tagging.Untag", "ui")
    @Test fun untagValueFails() = fails("val u = graph.untag", "ui")
    @Test fun untagMethodReferenceFails() = fails("val f = untag::untag", "picker")
    @Test fun schedulerTypeFails() = fails("val s: UploadScheduler", "settings")
    @Test fun schedulerConstructionFails() = fails("AndroidUploadScheduler(c)", "gallery")
    @Test fun debugSourceSetIsScanned() =
        assertTrue(screenCommandsViolations("untag.untag(id)", "src/debug/java/dev/clipsync/ui/X.kt").isNotEmpty())

    @Test fun commandsCallsPass() = passes(
        "commands.retry(id)\ncommands.untag(id)\ncommands.syncNow()\nCommandsGraph.commands(c).untag(id)", "ui",
    )
    @Test fun commandsReferenceAndResultTypePass() =
        passes("val f = Commands::untag\nval r: UntagResult = x\nCommandActions.UPLOAD_NOW", "ui")
    @Test fun commentsAndStringsPass() = passes("// untag.untag(id)\nval s = \"uploadScheduler.syncNow()\"", "gallery")
    @Test fun manualAddPasses() = passes("manualAdd.add(items, target)", "gallery")
    @Test fun nonScreenPackagesAreNotScanned() {
        passes("untag.untag(id)", "commands")
        passes("untag.untag(id)", "tagging")
    }

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertEquals(emptyList<String>(), files.flatMap { screenCommandsViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
