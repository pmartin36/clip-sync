package dev.clipsync.ui

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SCREEN_INTENTS_PATH = "src/main/java/dev/clipsync/ui/ScreenIntents.kt"
private val ACTIVITY_CLASS = Regex("""\b(SettingsActivity|PickerActivity)\s*::\s*class\b""")

/** One message per SettingsActivity or PickerActivity class reference outside ScreenIntents. */
fun screenIntentViolations(source: String, relPath: String): List<String> {
    if (relPath == SCREEN_INTENTS_PATH) return emptyList()
    return SourceScan.codeOnly(source).lines().mapIndexedNotNull { i, line ->
        ACTIVITY_CLASS.find(line)?.let { "$relPath:${i + 1}: ${it.value}" }
    }
}

class ScreenIntentsOwnershipTest {
    private fun path(pkg: String) = "src/main/java/dev/clipsync/$pkg/X.kt"
    private fun fails(code: String, pkg: String) = assertTrue(code, screenIntentViolations(code, path(pkg)).isNotEmpty())
    private fun passes(code: String, relPath: String) = assertEquals(code, emptyList<String>(), screenIntentViolations(code, relPath))

    @Test fun settingsActivityInWidgetFails() = fails("Intent(c, SettingsActivity::class.java)", "widget")
    @Test fun pickerActivityInNotifyFails() = fails("PickerActivity::class.java", "notify")

    @Test fun ownerExempt() = passes("Intent(c, SettingsActivity::class.java)\nIntent(c, PickerActivity::class.java)", SCREEN_INTENTS_PATH)
    @Test fun activityDeclarationPasses() = passes("class PickerActivity : ComponentActivity()", path("picker"))
    @Test fun commentPasses() = passes("// SettingsActivity::class.java", path("notify"))

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == SCREEN_INTENTS_PATH })
        assertEquals(emptyList<String>(), files.flatMap { screenIntentViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
